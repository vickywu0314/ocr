# OCR 接口文档

传入一张检验报告单图片的 URL,返回标准化的 JSON 结果。

- 地址:`https://gytest.beadspark.top/ocr`(测试环境)
- 鉴权:请求头 `X-App-Id` 和 `X-Api-Key`,由服务提供方单独发放
- **密钥只能放在后端**,不要写进网页、小程序或 App

## 识别

`POST /api/ocr/recognize`,`Content-Type: application/json`

| 字段 | 必填 | 说明 |
|---|---|---|
| `type` | 是 | 固定为 `LAB_REPORT` |
| `url` | 是 | 图片链接,http 或 https |

对图片链接的要求:

- 公网可以直接下载,不需要登录;带签名的临时链接可以使用,有效期建议不少于 5 分钟
- 内容是一张 jpg、png 或 bmp 图片,不超过 10MB;不支持 PDF
- 20 秒内能下载完

```bash
curl -X POST https://gytest.beadspark.top/ocr/api/ocr/recognize \
  -H 'Content-Type: application/json' \
  -H 'X-App-Id: 你的AppId' -H 'X-Api-Key: 你的密钥' \
  -d '{"type":"LAB_REPORT","url":"https://example.com/report.jpg"}'
```

通常几秒返回。调用方的超时时间建议设为 120 秒。

### 返回(虚构数据)

```json
{
  "code": "OK",
  "message": "",
  "requestId": "a1b2c3",
  "data": {
    "type": "LAB_REPORT",
    "report": {
      "hospital": "示例医院", "reportName": "血常规", "patientName": "张三", "gender": "男", "age": "30岁",
      "department": "内科", "specimenRaw": "全血", "specimen": "血", "diagnosis": null, "time": "2026-01-01 08:00:00"
    },
    "items": [
      {
        "rawName": "*红细胞压积(HCT)", "rawCode": null, "rawResult": "0.397", "rawUnit": "L/L",
        "rawRange": "0.35-0.45", "rawFlag": "", "method": null,
        "matchStatus": "MATCHED", "code": "BLD_HCT", "name": "红细胞压积", "candidates": [],
        "comparator": null, "value": 39.7, "textValue": null, "qualitative": null, "unit": "%",
        "rangeLow": 35, "rangeHigh": 45, "flag": "NORMAL",
        "confidence": 0.98, "needsReview": false, "reviewReasons": []
      }
    ],
    "summary": { "total": 1, "matched": 1, "needsReview": 0 }
  }
}
```

| 字段 | 说明 |
|---|---|
| `raw*`、`method` | 报告上的原文 |
| `matchStatus` | `MATCHED` 唯一命中;`AMBIGUOUS` 多个候选,见 `candidates`;`UNMATCHED` 没有命中。后两种 `code` 为 null |
| `code` / `name` | 标准编码和名称 |
| `value` | 数值。结果带 `<`、`>` 时符号在 `comparator`,两者要一起使用 |
| `textValue` | 非数字结果的原文,如 `阳性(1:320)` |
| `qualitative` | 定性项目:`POSITIVE` / `NEGATIVE` / `BORDERLINE` |
| `unit`、`rangeLow`、`rangeHigh` | 单位和参考区间,可能已换算为标准单位 |
| `flag` | `NORMAL` / `HIGH` / `LOW` / `CRITICAL_HIGH` / `CRITICAL_LOW` / null |
| `needsReview` / `reviewReasons` | 是否需要人工核对及原因 |

### 使用结果的规则

- **只自动填入 `matchStatus=MATCHED` 且 `needsReview=false` 的行**;其它行展示原文,由用户处理
- 保存前应让用户核对,识别结果不能直接作为诊断依据

### 需要核对的原因

| 值 | 含义 |
|---|---|
| `UNMATCHED` / `AMBIGUOUS` | 没有匹配到项目 / 有多个候选 |
| `NAME_UNKNOWN` / `CODE_CONFUSABLE` | 只靠代号匹配 / 代号可能误识 |
| `LOW_CONFIDENCE` | 识别置信度低 |
| `RESULT_EMPTY` / `RESULT_UNPARSED` | 没有结果 / 结果无法解析为数值 |
| `UNIT_MISSING` / `UNIT_UNKNOWN` / `UNIT_DIFFERENT` / `UNIT_CONFLICT` | 缺单位 / 单位不认识 / 不是标准单位 / 两处单位不一致 |
| `SPECIMEN_UNKNOWN` | 判断不了标本是血还是尿 |
| `FLAG_MISMATCH` | 印刷的高低标志与计算不一致 |
| `DUPLICATE_ITEM` | 同一项目出现多次 |

## 项目字典

`GET /api/ocr/lab-items`,同样需要鉴权。返回全部标准项目的 `code`、`name`、`specimen`、`unit`,用于配置编码与表单字段的对应关系。

## 错误

失败时外层结构相同,`data` 为 null。反馈问题时请提供 `requestId`。

| code | HTTP | 场景 | 处理 |
|---|---|---|---|
| `UNAUTHORIZED` | 401 | 身份错误 | 检查请求头 |
| `INVALID_PARAM` | 400 | 缺参数、JSON 格式错误、url 不合法或指向内网 | 修改请求(路径、方法、内容类型错误时为 404 / 405 / 415) |
| `IMAGE_DOWNLOAD_FAILED` | 400 | 图片下载失败或超时 | 检查链接是否有效、是否过期 |
| `INVALID_IMAGE` | 400 | 不是支持的图片、已损坏或太小 | 换图片 |
| `IMAGE_TOO_LARGE` | 413 | 图片过大 | 压缩后再试 |
| `NO_CONTENT_RECOGNIZED` | 422 | 没识别出检验项目 | 重新拍摄 |
| `OCR_BUSY` | 503 | 繁忙 | 等几秒后重试 |
| `OCR_QUOTA_EXCEEDED` | 503 | 识别额度用尽 | 联系服务提供方 |
| `OCR_PROVIDER_ERROR` | 502 | 识别服务异常 | 稍后重试 |
| `INTERNAL_ERROR` | 500 | 内部错误 | 联系服务提供方 |
