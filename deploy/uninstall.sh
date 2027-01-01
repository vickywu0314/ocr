#!/bin/bash
# 卸载 OCR 服务。用法:sudo ./uninstall.sh。会删除程序、配置和日志;不修改 Nginx。
set -eu
NAME=${NAME:-ocr-service}
[ "$(id -u)" = 0 ] || { echo "请用 sudo 运行" >&2; exit 1; }
[ -f "/opt/$NAME/ocr-service.jar" ] || { echo "没有安装 $NAME" >&2; exit 1; }
systemctl disable --now "$NAME" 2>/dev/null || true
rm -f "/etc/systemd/system/$NAME.service" "/etc/$NAME.env"
systemctl daemon-reload
rm -rf "/opt/$NAME" "/var/log/$NAME"
userdel "$NAME" 2>/dev/null || true
echo "已卸载 $NAME"
