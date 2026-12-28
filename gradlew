#!/usr/bin/env sh
# Gradle wrapper launcher script.
# При наличии локального gradle запускает его напрямую или через gradle/wrapper/gradle-wrapper.jar.
DIRNAME="$(cd "$(dirname "$0")" && pwd)"
if [ -f "$DIRNAME/gradle/wrapper/gradle-wrapper.jar" ]; then
  exec java -Xmx2048m -jar "$DIRNAME/gradle/wrapper/gradle-wrapper.jar" "$@"
elif command -v gradle >/dev/null 2>&1; then
  exec gradle "$@"
else
  echo "Ошибка: не найден gradle-wrapper.jar или системный gradle." >&2
  echo "Используйте Android Studio или GitHub Actions (.github/workflows/build-apk.yml)." >&2
  exit 1
fi
