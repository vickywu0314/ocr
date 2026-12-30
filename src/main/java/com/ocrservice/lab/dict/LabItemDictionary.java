package com.ocrservice.lab.dict;

import java.util.List;

/** 业务代码只依赖此接口,方便以后换成数据库。 */
public interface LabItemDictionary {

    /** 按清洗后的标准名称或别名精确查找。 */
    List<LabItem> findByAlias(String normalizedAlias);

    List<LabItem> findAll();
}
