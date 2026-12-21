# Replay для iPhone

Нативный проект SwiftUI (iOS 17+), отдельный от Android. Работает локальное Демо; для реальных провайдеров ключ вводится в приложении и хранится в Keychain. Новеллы и персонажей можно перенести из Android с помощью JSON-копии Replay. Оформление и ключи в копию не входят.

## Сборка

- **Симулятор:** откройте `ios/Replay.xcodeproj` в Xcode на Mac, выберите устройство iPhone Simulator и запустите Replay. Workflow в GitHub Actions собирает симулятор без подписи. Симуляторный архив не устанавливается на iPhone.
- **Свой iPhone:** в Xcode войдите в свой Apple Account, выберите свою команду в Signing & Capabilities, подключите устройство и запустите проект. Собственный Team и неизменный Bundle ID нужны для обновлений без переустановки.
- **TestFlight:** понадобится Apple Developer Program, настроенный App Store Connect и подписанный архив. Репозиторий не хранит приватные данные подписи.

Команда сборки симулятора:
```bash
xcodebuild -project ios/Replay.xcodeproj -scheme Replay \
  -configuration Debug -destination 'generic/platform=iOS Simulator' \
  CODE_SIGNING_ALLOWED=NO build
```

`bash ios/scripts/test-core.sh` проверяет формат копий Android/iOS, безопасное сохранение и подставные ответы провайдера без живых API-запросов.

Шрифты берутся из Android-ресурсов в этом же репозитории. Запустите `python3 ios/scripts/generate-project.py`, если добавили или переименовали исходник Swift.
