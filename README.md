# ocr-service

独立部署的图片识别服务:业务系统上传图片,服务调用百度云 OCR,返回标准化的结构数据。第一版支持检验报告单(`LAB_REPORT`)。

```
前端 → 业务系统后端 → 本服务 → 百度云 OCR
```

## 调用方必读

- **只自动回填 `matchStatus=MATCHED` 且 `needsReview=false` 的行。** 其它行展示 `raw*` 原文,由用户处理。
- 保存前应让用户核对,本服务不承诺结果可以直接入库,也不做医学诊断。
- `comparator` 不为空时(如 `<25.00`),不能只取 `value`。
- `matchStatus`:`MATCHED` 唯一命中;`AMBIGUOUS` 有多个候选,见 `candidates`;`UNMATCHED` 没有命中。后两种 `code` 为 null。

上线前必须确认:医院或公司允许把患者报告发送到百度公网接口;字典 `lab-items.yml` 已由检验科核对。

## 启动

需要 JDK 17 或以上。Maven 用自带的 `./mvnw`(本机 Maven 低于 3.6.3 时无法构建 Spring Boot 3)。

```bash
./mvnw verify

# 不需要百度密钥,固定返回一份虚构的报告
OCR_CLIENT_DEMO_KEY=demo-key java -jar target/ocr-service.jar --ocr.provider=mock

# 使用百度:先 cp .env.example .env 并填写 OCR_CLIENT_DEMO_KEY,.env 不会被提交
set -a; . ./.env; set +a
java -jar target/ocr-service.jar
```

Docker:

```bash
docker build -t ocr-service .
docker run --rm -p 8080:8080 --env-file .env ocr-service
# 使用外部字典:加上 -v /path/to/config:/app/config:ro,目录中放 lab-items.yml
```

## 调用示例

```bash
curl http://localhost:8080/actuator/health

curl -H 'X-App-Id: demo' -H 'X-Api-Key: demo-key' \
  -F 'file=@report.jpg' -F 'type=LAB_REPORT' \
  http://localhost:8080/api/ocr/recognize

# 字典:编码、名称、标本、单位
curl -H 'X-App-Id: demo' -H 'X-Api-Key: demo-key' http://localhost:8080/api/ocr/lab-items
```

除 `/actuator/health` 外都需要鉴权。图片支持 jpg、png、bmp,按文件头判断。

## 配置

百度密钥在 `application.yml` 中有默认值,可用环境变量覆盖;客户端 key 只从环境变量读取,**部署时必须设置**:

| 环境变量 | 说明 |
|---|---|
| `BAIDU_OCR_API_KEY` / `BAIDU_OCR_SECRET_KEY` | 可选,覆盖默认的百度密钥;设为空值会导致启动失败 |
| `OCR_CLIENT_DEMO_KEY` | 客户端 `demo` 的 key;必填,为空则该客户端不可用,调用返回 401 |

其它配置见 `src/main/resources/application.yml`,可用启动参数或环境变量覆盖:

| 配置项 | 默认值 | 说明 |
|---|---|---|
| `ocr.provider` | `baidu` | `baidu` 或 `mock` |
| `ocr.dict-path` | `file:./config/lab-items.yml` | 文件不存在时用内置字典 |
| `ocr.min-confidence` | `0.90` | 低于此值标记 `LOW_CONFIDENCE` |
| `ocr.max-upload-size` | `10MB` | 上传限制 |
| `ocr.max-pixels` | `50000000` | 解码前检查的像素总数上限 |
| `ocr.baidu.max-concurrent` | `2` | 同时处理的请求数,超出立即返回 `OCR_BUSY` |
| `ocr.baidu.connect-timeout` / `read-timeout` | `5s` / `30s` | |
| `ocr.baidu.retry-backoff` | `500ms` | 首次重试的等待时间,之后翻倍 |
| `ocr.clients` | `demo` | 允许调用的业务系统(`app-id`、`api-key`) |
| `ocr.log-dir` | `logs` | `unmatched-items.log` 所在目录 |

## 错误码

| code | HTTP | 场景 |
|---|---|---|
| `UNAUTHORIZED` | 401 | 调用方身份错误 |
| `INVALID_PARAM` | 400 | 缺参数、type 不支持(路径或方法不存在时为 404 / 405) |
| `INVALID_IMAGE` | 400 | 格式不支持、文件损坏、尺寸太小 |
| `IMAGE_TOO_LARGE` | 413 | 超过上传或像素限制,或压缩后仍超限 |
| `NO_CONTENT_RECOGNIZED` | 422 | 没识别出检验项目 |
| `OCR_BUSY` | 503 | 限流或并发已满,可稍后重试 |
| `OCR_QUOTA_EXCEEDED` | 503 | 百度额度用尽 |
| `OCR_PROVIDER_ERROR` | 502 | 百度返回其它错误或超时 |
| `INTERNAL_ERROR` | 500 | 未预期的异常 |

## 维护字典

编辑 `lab-items.yml` 后重启,格式见文件头部注释。校验不通过时启动失败,并指出具体条目。`logs/unmatched-items.log` 记录没匹配上的名称、代号、单位和标本,用来补充别名。

需求没有写明、按保守方式处理的情况:

- 名称结尾括号里是字典不认识的中文说明(如 `C反应蛋白(超敏)`)时不忽略它,返回 `UNMATCHED`
- 单位 `109/L`(上标丢失)不猜成 `10^9/L`,标记 `UNIT_UNKNOWN`
- 标准千分位 `1,234` 解析为 1234;`1,23`、`0,123` 等不标准的写法可能是小数点误识,标记 `RESULT_UNPARSED`
- 年龄、性别去掉开头的冒号(百度有时会带上),其余原样返回

## 扩展

- 新增厂商:实现 `OcrProvider`
- 新增单据类型:实现 `DocumentHandler` 并注册为 Bean,不改 Controller

## 隐私

图片只在内存中处理,不落盘。日志不记录图片、姓名、诊断、检验结果、token 和密钥。不要把真实报告放进仓库。
