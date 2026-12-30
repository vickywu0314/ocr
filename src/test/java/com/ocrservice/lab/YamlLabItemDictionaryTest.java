package com.ocrservice.lab;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ocrservice.OcrServiceApplication;
import com.ocrservice.lab.dict.YamlLabItemDictionary;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.core.io.ByteArrayResource;

class YamlLabItemDictionaryTest {
    private static final String CONFLICT = """
            items:
              - { code: A, name: "甲", specimen: "血", unit: "umol/L", aliases: ["X-1"] }
              - { code: B, name: "乙", specimen: "血", unit: "g/L", acceptUnits: ["μmol/L"], aliases: ["x1"] }
            """;

    private static void load(String yaml) {
        new YamlLabItemDictionary(new ByteArrayResource(yaml.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void reportsAliasConflict() {
        assertThatThrownBy(() -> load(CONFLICT)).hasMessageContaining("别名 X1 同时属于 A 和 B");
    }

    @Test
    void allowsSharedAliasWithDifferentUnitOrSpecimen() {
        load(CONFLICT.replace("μmol/L", "mg/L"));
        load(CONFLICT.replaceFirst("血", "尿"));
    }

    @Test
    void reportsDuplicateCodeAndMissingFields() {
        assertThatThrownBy(() -> load("""
                items:
                  - { code: A, name: "甲", specimen: "血", unit: "" }
                  - { code: A, name: "乙", specimen: "血", unit: "" }
                  - { code: C, specimen: "汗" }
                """)).hasMessageContaining("第 2 项(A) code 重复")
                .hasMessageContaining("第 3 项(C) 缺少 name").hasMessageContaining("第 3 项(C) specimen")
                .hasMessageContaining("第 3 项(C) 缺少 unit");
    }

    @Test
    void applicationFailsToStartOnConflict(@TempDir Path dir) throws Exception {
        Path file = Files.writeString(dir.resolve("dict.yml"), CONFLICT);
        assertThatThrownBy(() -> start("--ocr.provider=mock", "--ocr.dict-path=file:" + file))
                .hasStackTraceContaining("别名 X1 同时属于 A 和 B");
    }

    @Test
    void applicationFailsToStartWithoutBaiduKeys() {
        assertThatThrownBy(() -> start("--ocr.provider=baidu", "--ocr.baidu.api-key=", "--ocr.baidu.secret-key="))
                .hasStackTraceContaining("缺少百度密钥");
    }

    private static void start(String... args) {
        String[] all = java.util.Arrays.copyOf(args, args.length + 2);
        all[args.length] = "--server.port=0";
        all[args.length + 1] = "--ocr.log-dir=target/test-logs";
        new SpringApplicationBuilder(OcrServiceApplication.class).run(all).close();
    }
}
