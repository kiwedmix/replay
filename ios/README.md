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


### Шрифты новелл

В настройках оформления можно оставить TT2020, выбрать системный шрифт,
открыть системный выбор iOS или добавить файл `.ttf` / `.otf` из «Файлов».
Импортированный шрифт хранится локально; он не входит в резервную копию Replay
и исключён из резервной копии устройства. Файловый импорт не требует Fonts capability.
Чтобы системный выбор показывал установленные другими приложениями шрифты,
сборка должна быть подписана с доступом **Fonts → Use Installed Fonts**;
у подходящих команд можно указать `CODE_SIGN_ENTITLEMENTS=Replay/Replay.entitlements`.
Этот флаг не включён по умолчанию, чтобы не мешать сборке с Personal Team.

### Mac (Catalyst) и архив для физического iPhone

- `bash ios/scripts/package-mac-catalyst.sh /путь/к/сборкам` создаёт
  `Replay-macOS-Catalyst-universal.dmg`. Скрипт проверяет обе архитектуры
  (`arm64` для Apple Silicon и `x86_64` для Intel). Подпись ad hoc
  предназначена для локальной проверки: это **не** Developer ID и в сборке
  нет нотарификации. Gatekeeper может не позволить открыть загруженную
  сборку; для обычной установки на другом Mac нужна подписанная и
  [нотарифицированная сборка](https://developer.apple.com/documentation/security/notarizing-macos-software-before-distribution).
- `bash ios/scripts/package-ios-device.sh /путь/к/сборкам` создаёт
  `Replay-iOS-Device-unsigned.xcarchive.zip` для архитектуры iPhone
  (`arm64`). Это архив для разработки, **не устанавливаемый IPA**.
  Для установки нужен подписанный проект или экспорт подписанной сборки
  с профилем, который разрешает запуск на устройстве.
- Эти два артефакта создаёт отдельный GitHub Actions workflow **Replay Mac and
  device builds**. Workflow симулятора остаётся отдельным.
