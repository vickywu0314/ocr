package com.ocrservice.lab.parse;

import com.ocrservice.lab.dict.LabItem;
import com.ocrservice.lab.dict.LabItemDictionary;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/** 把名称和代号匹配到字典。只做整名精确匹配,不做包含或相似度匹配。 */
@Component
public class LabItemMatcher {

    public record Match(MatchStatus status, LabItem item, List<LabItem> candidates, Set<ReviewReason> reasons) {
        static Match unmatched() {
            return new Match(MatchStatus.UNMATCHED, null, List.of(), EnumSet.of(ReviewReason.UNMATCHED));
        }

        static Match ambiguous(List<LabItem> candidates, Set<ReviewReason> reasons) {
            reasons.add(ReviewReason.AMBIGUOUS);
            return new Match(MatchStatus.AMBIGUOUS, null, candidates, reasons);
        }
    }

    /** 名称查字典的结果;bracketCode 是从名称结尾括号中拆出的代号,没有拆分时为空串。 */
    private record NameLookup(List<LabItem> hits, String bracketCode) {
    }

    private final LabItemDictionary dictionary;

    public LabItemMatcher(LabItemDictionary dictionary) {
        this.dictionary = dictionary;
    }

    /** @param unitKey 规范化后的单位,没有单位时为空串 */
    public Match match(String rawName, String rawCode, String unitKey, Specimen specimen) {
        if (specimen == Specimen.OTHER) {
            return Match.unmatched();
        }
        NameLookup name = lookupName(rawName);
        String code = NameNormalizer.key(rawCode);
        List<LabItem> allByCode = dictionary.findByAlias(code);
        if (allByCode.isEmpty()) {
            allByCode = dictionary.findByAlias(name.bracketCode());
        }
        List<LabItem> byName = filter(name.hits(), specimen);
        List<LabItem> byCode = filter(allByCode, specimen);

        // 名称在字典里,但属于另一种标本:不能再靠代号匹配到本标本的项目
        if (byName.isEmpty() && !name.hits().isEmpty()) {
            return Match.unmatched();
        }

        Set<ReviewReason> reasons = EnumSet.noneOf(ReviewReason.class);
        List<LabItem> found;
        if (!byName.isEmpty() && !byCode.isEmpty()) {
            found = byName.stream().filter(byCode::contains).toList();
            if (found.isEmpty()) {
                Set<LabItem> union = new LinkedHashSet<>(byName);
                union.addAll(byCode);
                return Match.ambiguous(List.copyOf(union), reasons);
            }
        } else if (!byName.isEmpty()) {
            found = byName;
        } else {
            found = byCode;
            if (found.isEmpty() && allByCode.isEmpty()) {
                found = lookupConfusable(code.isEmpty() ? name.bracketCode() : code, specimen);
                reasons.add(ReviewReason.CODE_CONFUSABLE);
            }
            if (found.isEmpty()) {
                return Match.unmatched();
            }
            if (!Texts.isBlank(rawName)) {
                reasons.add(ReviewReason.NAME_UNKNOWN);
            }
        }

        found = narrowByUnit(found, unitKey);
        return found.size() == 1
                ? new Match(MatchStatus.MATCHED, found.get(0), List.of(), reasons)
                : Match.ambiguous(found, reasons);
    }

    /** 顺序不能变:整名 → 去行号 → 拆括号。先拆括号会把 Lp(a) 拆坏,先去数字会把 25-羟基维生素D 改坏。 */
    private NameLookup lookupName(String rawName) {
        List<String> variants = new ArrayList<>(List.of(NameNormalizer.key(rawName)));
        NameNormalizer.keyWithoutLineNumber(rawName).ifPresent(variants::add);
        for (String variant : variants) {
            List<LabItem> hits = dictionary.findByAlias(variant);
            if (!hits.isEmpty()) {
                return new NameLookup(hits, "");
            }
        }
        String bracketCode = "";
        for (String variant : variants) {
            Optional<NameNormalizer.NameAndCode> split = NameNormalizer.splitBracket(variant);
            if (split.isEmpty()) {
                continue;
            }
            String inner = split.get().code();
            // 括号里是不认识的中文说明(如 "C反应蛋白(超敏)")时它不是代号,忽略它可能匹配到另一个项目
            if (Texts.hasHan(inner) && dictionary.findByAlias(inner).isEmpty()) {
                continue;
            }
            bracketCode = inner;
            List<LabItem> hits = dictionary.findByAlias(split.get().name());
            if (!hits.isEmpty()) {
                return new NameLookup(hits, inner);
            }
        }
        return new NameLookup(List.of(), bracketCode);
    }

    /** 代号的易混字符折叠匹配,只接受唯一命中。 */
    private List<LabItem> lookupConfusable(String code, Specimen specimen) {
        if (code.isEmpty()) {
            return List.of();
        }
        String folded = NameNormalizer.foldConfusable(code);
        List<LabItem> hits = filter(dictionary.findAll(), specimen).stream()
                .filter(item -> Stream.concat(Stream.of(item.name()), item.aliases().stream())
                        .anyMatch(alias -> NameNormalizer.foldConfusable(NameNormalizer.key(alias)).equals(folded)))
                .toList();
        return hits.size() == 1 ? hits : List.of();
    }

    private static List<LabItem> filter(List<LabItem> items, Specimen specimen) {
        if (specimen.label() == null) {
            return items;
        }
        return items.stream().filter(item -> item.specimen().equals(specimen.label())).toList();
    }

    private static List<LabItem> narrowByUnit(List<LabItem> items, String unitKey) {
        if (items.size() < 2 || unitKey.isEmpty()) {
            return items;
        }
        List<LabItem> narrowed = items.stream().filter(item -> item.unitKeys().contains(unitKey)).toList();
        return narrowed.isEmpty() ? items : narrowed;
    }
}
