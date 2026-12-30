package com.ocrservice.document;

/** 每种单据类型一个实现;新增类型只需新增一个 Bean,不改 Controller。 */
public interface DocumentHandler {

    /** 接口参数 type 的取值。 */
    String type();

    Outcome handle(byte[] upload);

    /**
     * @param data          返回给调用方的数据
     * @param rows          行数,仅用于日志
     * @param providerLogId 厂商的请求编号,仅用于日志
     */
    record Outcome(Object data, int rows, String providerLogId) {
    }
}
