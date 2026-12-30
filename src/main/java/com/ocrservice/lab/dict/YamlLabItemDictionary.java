package com.ocrservice.lab.dict;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.ocrservice.config.OcrProperties;
import com.ocrservice.lab.parse.NameNormalizer;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

/** 从 YAML 加载字典。校验不通过时抛出异常,服务启动失败。 */
@Component
public class YamlLabItemDictionary implements LabItemDictionary {
    private static final Logger log = LoggerFactory.getLogger(YamlLabItemDictionary.class);
    private static final Set<String> SPECIMENS = Set.of("血", "尿");

    private record DictFile(List<LabItem> items) {
    }

    private final List<LabItem> items;
    private final Map<String, List<LabItem>> index;

    @Autowired
    public YamlLabItemDictionary(OcrProperties properties, ResourceLoader resourceLoader) {
        this(locate(properties.dictPath(), resourceLoader));
    }

    public YamlLabItemDictionary(Resource resource) {
        try (InputStream in = resource.getInputStream()) {
            DictFile file = new ObjectMapper(new YAMLFactory()).readValue(in, DictFile.class);
            this.items = file == null || file.items() == null ? List.of() : List.copyOf(file.items());
        } catch (IOException e) {
            throw new IllegalStateException("字典读取失败 " + resource.getDescription() + ": " + e.getMessage(), e);
        }
        List<String> errors = checkFields(items);
        this.index = errors.isEmpty() ? buildIndex(items) : Map.of();
        errors.addAll(checkAliasConflicts(index));
        if (!errors.isEmpty()) {
            throw new IllegalStateException(
                    "字典校验失败 " + resource.getDescription() + ":\n  " + String.join("\n  ", errors));
        }
        log.info("已加载检验项目字典 {},共 {} 项", resource.getDescription(), items.size());
    }

    @Override
    public List<LabItem> findByAlias(String normalizedAlias) {
        return index.getOrDefault(normalizedAlias, List.of());
    }

    @Override
    public List<LabItem> findAll() {
        return items;
    }

    private static Resource locate(String path, ResourceLoader loader) {
        Resource external = loader.getResource(path);
        return external.exists() ? external : new ClassPathResource("lab-items.yml");
    }

    private static List<String> checkFields(List<LabItem> items) {
        List<String> errors = new ArrayList<>();
        if (items.isEmpty()) {
            errors.add("字典没有任何条目");
        }
        Set<String> codes = new HashSet<>();
        for (int i = 0; i < items.size(); i++) {
            LabItem item = items.get(i);
            if (item == null) {
                errors.add("第 " + (i + 1) + " 项为空");
                continue;
            }
            String label = "第 " + (i + 1) + " 项(" + item.code() + ")";
            if (isBlank(item.code())) {
                errors.add(label + " 缺少 code");
            } else if (!codes.add(item.code())) {
                errors.add(label + " code 重复");
            }
            if (isBlank(item.name())) {
                errors.add(label + " 缺少 name");
            }
            if (item.specimen() == null || !SPECIMENS.contains(item.specimen())) {
                errors.add(label + " specimen 必须是 血 或 尿");
            }
            if (item.unit() == null) {
                errors.add(label + " 缺少 unit,无单位时写 \"\"");
            }
            if (item.aliases().stream().anyMatch(a -> NameNormalizer.key(a).isEmpty())) {
                errors.add(label + " 存在空别名");
            }
            if (item.acceptUnits().stream().anyMatch(YamlLabItemDictionary::isBlank)) {
                errors.add(label + " acceptUnits 存在空值");
            }
            if (item.conversions().stream().anyMatch(c -> isBlank(c.from()) || c.factor() == null
                    || c.factor().compareTo(BigDecimal.ZERO) <= 0)) {
                errors.add(label + " conversions 需要 from 和大于 0 的 factor");
            }
        }
        return errors;
    }

    private static Map<String, List<LabItem>> buildIndex(List<LabItem> items) {
        Map<String, List<LabItem>> index = new LinkedHashMap<>();
        for (LabItem item : items) {
            Set<String> keys = new LinkedHashSet<>();
            Stream.concat(Stream.of(item.name()), item.aliases().stream()).map(NameNormalizer::key).forEach(keys::add);
            keys.forEach(key -> index.computeIfAbsent(key, k -> new ArrayList<>()).add(item));
        }
        index.replaceAll((key, list) -> List.copyOf(list));
        return index;
    }

    /** 同一标本下别名可以重复,但必须能靠单位区分。 */
    private static List<String> checkAliasConflicts(Map<String, List<LabItem>> index) {
        List<String> errors = new ArrayList<>();
        index.forEach((alias, list) -> {
            for (int i = 0; i < list.size(); i++) {
                for (int j = i + 1; j < list.size(); j++) {
                    LabItem a = list.get(i);
                    LabItem b = list.get(j);
                    if (a.specimen().equals(b.specimen()) && !Collections.disjoint(a.unitKeys(), b.unitKeys())) {
                        errors.add("别名 " + alias + " 同时属于 " + a.code() + " 和 " + b.code() + ",且单位有交集");
                    }
                }
            }
        });
        return errors;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
