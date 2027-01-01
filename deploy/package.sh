#!/bin/bash
# 生成离线安装包。用法:先 ./mvnw verify,再 deploy/package.sh 输出目录
set -eu
ROOT=$(cd "$(dirname "$0")/.." && pwd)
OUT=$(cd "$1" && pwd)
N=ocr-service-1.0.0
T=$(mktemp -d)
trap 'rm -rf "$T"' EXIT
mkdir "$T/$N"
cd "$T"
curl -sSf 'https://api.adoptium.net/v3/assets/latest/17/hotspot?architecture=x64&image_type=jre&os=linux&vendor=eclipse' > meta.json
python3 -I -c 'import json,sys; p=json.load(open(sys.argv[1]))[0]["binary"]["package"]; print(p["link"]); print(p["checksum"])' meta.json > meta
curl -sSfL -o "$N/jre.tar.gz" "$(sed -n 1p meta)"
[ "$(shasum -a 256 "$N/jre.tar.gz" | cut -d' ' -f1)" = "$(sed -n 2p meta)" ] || { echo "JRE 校验失败" >&2; exit 1; }
cp "$ROOT/target/ocr-service.jar" "$ROOT/docs/API.md" "$ROOT/src/main/resources/lab-items.yml" "$N/"
cp "$ROOT"/deploy/{install.sh,uninstall.sh,ocr-service.env.example,nginx-ocr.conf,部署文档.md} "$N/"
chmod 755 "$N/install.sh" "$N/uninstall.sh"
(cd "$N" && shasum -a 256 ocr-service.jar jre.tar.gz install.sh ocr-service.env.example > SHA256SUMS)
COPYFILE_DISABLE=1 tar --no-xattrs -czf "$OUT/$N-linux-x64.tar.gz" "$N"
ls -l "$OUT/$N-linux-x64.tar.gz"
