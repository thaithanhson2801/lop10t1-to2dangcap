#!/usr/bin/env bash
set -euo pipefail

# ==============================================================================
# Ubuntu / Debian 24/7 Setup Script for Java 17 Discord Bot (sod-discord-bot)
# Tự động cài Java 17, tạo tài khoản riêng, cấu hình systemd tự khởi động lại.
# Cách dùng trên VPS Ubuntu:
#   sudo bash setup-discord-bot-vps.sh /duong/dan/toi/bot_discord
# (Nếu không truyền tham số, script dùng thư mục hiện tại hoặc /opt/bot_discord)
# ==============================================================================

if [ "$(id -u)" -ne 0 ]; then
  echo "[LỖI] Vui lòng chạy script với quyền root: sudo bash $0 [thư_mục_bot]"
  exit 1
fi

APP_DIR="/opt/bot_discord"
SERVICE_USER="discordbot"
SERVICE_NAME="sod-discord-bot"
SOURCE_DIR="${1:-$(pwd)}"

echo "=== [1/6] Cập nhật Ubuntu và cài Java 17 + công cụ cần thiết ==="
export DEBIAN_FRONTEND=noninteractive
apt-get update -y
apt-get install -y --no-install-recommends \
  openjdk-17-jre-headless \
  ca-certificates \
  curl \
  screen \
  unzip

java -version

echo "=== [2/6] Tạo tài khoản hệ thống chạy bot (không dùng quyền root) ==="
if ! id "$SERVICE_USER" >/dev/null 2>&1; then
  useradd --system --create-home --home-dir "$APP_DIR" --shell /usr/sbin/nologin "$SERVICE_USER"
fi

echo "=== [3/6] Chuẩn bị thư mục bot tại $APP_DIR ==="
mkdir -p "$APP_DIR/target" "$APP_DIR/data"

if [ "$SOURCE_DIR" != "$APP_DIR" ] && [ -f "$SOURCE_DIR/target/sod-discord-bot.jar" ]; then
  echo "Đang sao chép tệp bot từ $SOURCE_DIR sang $APP_DIR ..."
  cp -f "$SOURCE_DIR/target/sod-discord-bot.jar" "$APP_DIR/target/sod-discord-bot.jar"

  for f in config.json words.json .env.example; do
    if [ -f "$SOURCE_DIR/$f" ]; then
      cp -f "$SOURCE_DIR/$f" "$APP_DIR/$f"
    fi
  done

  if [ -d "$SOURCE_DIR/data" ] && [ -z "$(ls -A "$APP_DIR/data" 2>/dev/null || true)" ]; then
    cp -rn "$SOURCE_DIR/data/." "$APP_DIR/data/" || true
  fi

  if [ ! -f "$APP_DIR/.env" ] && [ -f "$SOURCE_DIR/.env" ]; then
    cp "$SOURCE_DIR/.env" "$APP_DIR/.env"
  fi
fi

if [ ! -f "$APP_DIR/target/sod-discord-bot.jar" ]; then
  echo ""
  echo "[LỖI] Không tìm thấy $APP_DIR/target/sod-discord-bot.jar."
  echo "Hãy upload thư mục bot_discord (gồm target/sod-discord-bot.jar, config.json, words.json, data/, .env) lên VPS"
  echo "rồi chạy lại: sudo bash $0 /duong/dan/toi/bot_discord"
  exit 1
fi

if [ ! -f "$APP_DIR/.env" ]; then
  echo "Chưa có tệp .env — tạo mẫu tại $APP_DIR/.env (hãy điền DISCORD_TOKEN của bạn)."
  if [ -f "$APP_DIR/.env.example" ]; then
    cp "$APP_DIR/.env.example" "$APP_DIR/.env"
  else
    cat > "$APP_DIR/.env" <<'ENVEOF'
DISCORD_TOKEN=DIEN_TOKEN_BOT_CUA_BAN_VAO_DAY
DELETEALL_PASSWORD=MAT_KHAU_RESET_RIENG_CUA_BAN
ENVEOF
  fi
fi

if ! grep -qE '^DELETEALL_PASSWORD=.+' "$APP_DIR/.env" ||
   grep -qE '^DELETEALL_PASSWORD=(MAT_KHAU_RESET_RIENG_CUA_BAN|PASTE.*|DIEN.*)$' "$APP_DIR/.env"; then
  sed -i '/^DELETEALL_PASSWORD=/d' "$APP_DIR/.env"
  echo "DELETEALL_PASSWORD=MAT_KHAU_RESET_RIENG_CUA_BAN" >> "$APP_DIR/.env"
fi

echo "=== [4/6] Siết quyền bảo mật tệp cấu hình và .env ==="
chown -R "$SERVICE_USER:$SERVICE_USER" "$APP_DIR"
chmod 750 "$APP_DIR"
chmod 600 "$APP_DIR/.env"
chmod 644 "$APP_DIR/target/sod-discord-bot.jar"

JAVA_BIN="$(command -v java)"

echo "=== [5/6] Tạo dịch vụ systemd ($SERVICE_NAME.service) chạy 24/7 ==="
cat > "/etc/systemd/system/${SERVICE_NAME}.service" <<EOF
[Unit]
Description=Discord Bot (sod-discord-bot Java 17)
After=network-online.target
Wants=network-online.target

[Service]
Type=simple
User=${SERVICE_USER}
Group=${SERVICE_USER}
WorkingDirectory=${APP_DIR}
EnvironmentFile=-${APP_DIR}/.env
ExecStart=${JAVA_BIN} -Xms128m -Xmx512m -jar ${APP_DIR}/target/sod-discord-bot.jar
Restart=always
RestartSec=5
NoNewPrivileges=true
PrivateTmp=true
ProtectSystem=strict
ReadWritePaths=${APP_DIR}/data
ReadWritePaths=${APP_DIR}/config.json
StandardOutput=journal
StandardError=journal

[Install]
WantedBy=multi-user.target
EOF

systemctl daemon-reload
systemctl enable "${SERVICE_NAME}.service"

echo "=== [6/6] Kiểm tra token và khởi động bot ==="
if grep -qE '^DELETEALL_PASSWORD=(MAT_KHAU_RESET_RIENG_CUA_BAN|PASTE.*|DIEN.*)$' "$APP_DIR/.env"; then
  echo "[LƯU Ý] Bạn chưa đặt DELETEALL_PASSWORD riêng."
fi

if grep -qE '^DISCORD_TOKEN=.*(DIEN_TOKEN|your_token|example|$)' "$APP_DIR/.env" 2>/dev/null && \
   ! grep -qE '^DISCORD_TOKEN=[MN][A-Za-z0-9_-]{20,}\.' "$APP_DIR/.env" 2>/dev/null; then
  echo "[LƯU Ý] Bạn chưa điền DISCORD_TOKEN thật vào $APP_DIR/.env."
  echo "Sửa xong bằng: sudo nano $APP_DIR/.env"
  echo "Sau đó khởi động bot: sudo systemctl restart ${SERVICE_NAME}"
else
  systemctl restart "${SERVICE_NAME}.service"
  sleep 2
  systemctl --no-pager --full status "${SERVICE_NAME}.service" || true
fi

echo ""
echo "=== HOÀN TẤT CÀI ĐẶT UBUNTU 24/7 ==="
echo "Xem trạng thái:  sudo systemctl status ${SERVICE_NAME}"
echo "Xem log live:    sudo journalctl -u ${SERVICE_NAME} -f"
echo "Khởi động lại:   sudo systemctl restart ${SERVICE_NAME}"
echo "Dừng bot:        sudo systemctl stop ${SERVICE_NAME}"
