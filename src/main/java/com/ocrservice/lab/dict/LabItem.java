package com.ocrservice.lab.dict;

import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import com.ocrservice.lab.parse.UnitNormalizer;

/** 字典中的一个标准项目,字段含义见 lab-items.yml 头部注释。 */
public record LabItem(String code, String name, String specimen, String unit, List<String> acceptUnits,
                      List<Conversion> conversions, List<String> aliases, ResultType resultType) {

    public enum ResultType { QUANTITATIVE, QUALITATIVE }

    /** 原单位的数值乘以 factor 得到标准单位的数值。 */
    public record Conversion(String from, BigDecimal factor) {
    }

    public LabItem {
        acceptUnits = acceptUnits == null ? List.of() : List.copyOf(acceptUnits);
        conversions = conversions == null ? List.of() : List.copyOf(conversions);
        aliases = aliases == null ? List.of() : List.copyOf(aliases);
        resultType = resultType == null ? ResultType.QUANTITATIVE : resultType;
    }

    /** 该项目认识的所有单位(规范化后),包括标准单位、可接受单位和可换算单位。 */
    public Set<String> unitKeys() {
        Set<String> keys = new LinkedHashSet<>();
        keys.add(UnitNormalizer.key(unit));
        acceptUnits.forEach(u -> keys.add(UnitNormalizer.key(u)));
        conversions.forEach(c -> keys.add(UnitNormalizer.key(c.from())));
        return keys;
    }
}
