# ocr-service

独立部署的图片识别工具:传入图片 URL,返回标准化的 JSON 数据。运行时只依赖百度云 OCR,不依赖数据库或其它业务系统。第一版支持检验报告单(`LAB_REPORT`)。

```
调用方后端 → 本服务(下载图片)→ 百度云 OCR
```

接口的完整说明见 [docs/API.md](docs/API.md),可以直接发给调用方。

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

部署到服务器:见 [deploy/部署文档.md](deploy/部署文档.md)。离线安装包用 `deploy/package.sh 输出目录` 生成。

## 调用示例

```bash
curl http://localhost:8080/actuator/health

curl -H 'X-App-Id: demo' -H 'X-Api-Key: demo-key' \
  -H 'Content-Type: application/json' \
  -d '{"type":"LAB_REPORT","url":"https://example.com/report.jpg"}' \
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
| `ocr.max-image-size` | `10MB` | 下载的图片大小上限 |
| `ocr.download.connect-timeout` / `total-timeout` | `5s` / `20s` | 下载图片的连接超时和总时长 |
| `ocr.download.max-concurrent` | `4` | 同时下载的图片数,超出返回 `OCR_BUSY` |
| `ocr.download.trusted-hosts` | `.cos.ap-beijing.myqcloud.com` | 允许解析到内网地址的域名,见下 |
| `ocr.max-pixels` | `50000000` | 解码前检查的像素总数上限 |
| `ocr.baidu.max-concurrent` | `2` | 同时处理的请求数,超出立即返回 `OCR_BUSY` |
| `ocr.baidu.connect-timeout` / `read-timeout` | `5s` / `30s` | |
| `ocr.baidu.retry-backoff` | `500ms` | 首次重试的等待时间,之后翻倍 |
| `ocr.clients` | `demo` | 允许调用的业务系统(`app-id`、`api-key`) |
| `ocr.log-dir` | `logs` | `unmatched-items.log` 所在目录 |

## 图片 URL 的访问限制

只下载公网地址的图片,重定向后的地址同样检查,防止有人借本服务访问服务器内网。在腾讯云服务器上,同地域的 COS 域名会解析到内网地址,所以放行了北京地域的 COS。调用方的图片放在其它会解析到内网的域名时,加到 `ocr.download.trusted-hosts`;只填自己信任的域名。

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

图片只在内存中处理,不落盘。日志不记录图片、图片 URL、姓名、诊断、检验结果、token 和密钥。不要把真实报告放进仓库。
