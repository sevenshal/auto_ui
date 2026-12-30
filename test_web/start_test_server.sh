#!/bin/zsh
# 在局域网启动 AutoUI Bridge 测试页
# 用法：./start_test_server.sh [端口，默认 8765]
PORT="${1:-8765}"
IP="$(ipconfig getifaddr en0 2>/dev/null || ipconfig getifaddr en1 2>/dev/null || echo '127.0.0.1')"
cd "$(dirname "$0")" || exit 1
echo "AutoUI Bridge 测试台已启动："
echo "  测试台：http://${IP}:${PORT}/"
echo "  目标页：http://${IP}:${PORT}/target.html"
echo "在 AutoUI App 的「配置」中填入测试台地址，或执行："
echo "  adb shell am start -n com.autoui.bridge/.MainActivity --es url http://${IP}:${PORT}/"
exec python3 -m http.server "$PORT" --bind 0.0.0.0
