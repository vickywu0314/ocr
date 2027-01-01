#!/bin/bash
# 安装或升级 OCR 服务。用法:sudo ./install.sh
# 可选环境变量:PORT(默认 18090)、HEAP(Java 堆上限,默认 800m)、NAME(服务名,默认 ocr-service)
# 只安装程序本身,不修改 Nginx 和防火墙。
set -eu
NAME=${NAME:-ocr-service}
PORT=${PORT:-18090}
HEAP=${HEAP:-800m}
DIR=/opt/$NAME
ENV_FILE=/etc/$NAME.env
LOG_DIR=/var/log/$NAME
UNIT=/etc/systemd/system/$NAME.service
SRC=$(cd "$(dirname "$0")" && pwd)

fail() { echo "错误:$*" >&2; exit 1; }

[ "$(id -u)" = 0 ] || fail "请用 sudo 运行"
command -v systemctl >/dev/null || fail "需要使用 systemd 的 Linux"
command -v curl >/dev/null || fail "需要 curl"
[ "$(uname -m)" = x86_64 ] || fail "安装包自带的 Java 只支持 x86_64,当前是 $(uname -m)"
(cd "$SRC" && sha256sum -c --quiet SHA256SUMS) || fail "安装包文件不完整,请重新上传"

UPGRADE=0
[ -f "$DIR/ocr-service.jar" ] && UPGRADE=1
if [ $UPGRADE = 0 ] && ss -ltn | awk '{print $4}' | grep -q ":$PORT\$"; then
  fail "端口 $PORT 已被占用,请换一个:sudo PORT=其它端口 ./install.sh"
fi

id "$NAME" >/dev/null 2>&1 || useradd --system --no-create-home --shell /sbin/nologin "$NAME"
mkdir -p "$DIR"
install -d -m 750 -o "$NAME" -g "$NAME" "$LOG_DIR"

# Java
rm -rf "$DIR/jre.new"; mkdir "$DIR/jre.new"
tar xzf "$SRC/jre.tar.gz" -C "$DIR/jre.new" --strip-components=1 --no-same-owner
"$DIR/jre.new/bin/java" -version >/dev/null 2>&1 || fail "自带的 Java 无法在本机运行"
[ $UPGRADE = 0 ] || systemctl stop "$NAME"
rm -rf "$DIR/jre"; mv "$DIR/jre.new" "$DIR/jre"

# 程序;升级时保留上一版
[ $UPGRADE = 0 ] || cp -p "$DIR/ocr-service.jar" "$DIR/ocr-service.jar.bak"
install -m 644 "$SRC/ocr-service.jar" "$DIR/ocr-service.jar"

# 配置;已存在时不覆盖
if [ ! -f "$ENV_FILE" ]; then
  KEY=$(head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n')
  (umask 077; sed "s/^OCR_CLIENT_DEMO_KEY=.*/OCR_CLIENT_DEMO_KEY=$KEY/" "$SRC/ocr-service.env.example" > "$ENV_FILE")
fi

cat > "$UNIT" <<UNIT_EOF
[Unit]
Description=OCR service ($NAME)
After=network-online.target
Wants=network-online.target

[Service]
User=$NAME
Group=$NAME
WorkingDirectory=$DIR
EnvironmentFile=$ENV_FILE
ExecStart=$DIR/jre/bin/java -Xmx$HEAP -XX:+ExitOnOutOfMemoryError -Djava.awt.headless=true -jar $DIR/ocr-service.jar --server.address=127.0.0.1 --server.port=$PORT --ocr.log-dir=$LOG_DIR
SuccessExitStatus=143
Restart=on-failure
RestartSec=5
NoNewPrivileges=true
ProtectSystem=full
ProtectHome=true
PrivateTmp=true

[Install]
WantedBy=multi-user.target
UNIT_EOF
systemctl daemon-reload
systemctl enable "$NAME" >/dev/null 2>&1
systemctl restart "$NAME"

for _ in $(seq 60); do
  if curl -sf "http://127.0.0.1:$PORT/actuator/health" >/dev/null; then
    echo "安装成功:$NAME 正在 127.0.0.1:$PORT 运行"
    echo "配置文件:$ENV_FILE(调用密钥在其中的 OCR_CLIENT_DEMO_KEY)"
    grep -q '^BAIDU_OCR_API_KEY=' "$ENV_FILE" || echo "注意:当前使用包内自带的测试用百度密钥,生产环境请在配置文件中更换"
    exit 0
  fi
  sleep 1
done
journalctl -u "$NAME" --no-pager -n 30 >&2 || true
fail "服务没有正常启动,日志见上"
