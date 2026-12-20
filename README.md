# OpenStation для СберПортала

Порт OpenStation 2.0.12 для СберПортала `stargate` с Android 9 и 32-битной средой ARM. Один APK содержит домашний экран, голосовую службу, локальный веб-пульт и модели распознавания слова активации. Прошивка, root и изменение системных разделов для установки не требуются.

**Для Портала используйте только APK из `build/portal`.** В истории и рабочем дереве сохранены [документация Max](README-MAX.md), каталог `firmware`, флешеры и скрипты исходного проекта. Они рассчитаны на другое устройство. Запускать их на СберПортале нельзя.

## Сборка

Проверенная среда на macOS — JDK 17, Android SDK 35, Build Tools 35.0.1, NDK 25.2.9519653, CMake 3.22.1 с Ninja, Python 3.9+, Gradle 8.13 и компилятор C++17 для тестов. Скрипт берёт компилятор Kotlin из дистрибутива Gradle в `GRADLE_HOME` или кэше Gradle Wrapper.

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 17)
export ANDROID_HOME="$HOME/Library/Android/sdk"
portal/native.sh
portal/apk.sh
portal/test.sh build/portal/OpenStation-SberPortal-2.0.12.apk
```

Первая сборка загружает Sherpa ONNX 2.0.2 и проверяет SHA-256 архива. Для обновлений сохраняйте ключ подписи. По умолчанию используется локальная отладочная подпись из `~/.android/debug.keystore` или новый ключ в `build/portal/debug.keystore`. Такой APK предназначен для личной установки. Сборка с `--emulator` у обоих скриптов создаёт отдельный ARM64 APK только для тестов.

## Запуск

Укажите в `SERIAL` идентификатор Портала из `adb devices -l`. Сначала убедитесь, что это `stargate`. На устройстве должна работать одна версия OpenStation. Служба использует TCP 8080 и UDP 8086–8087.

```bash
adb -s "$SERIAL" shell getprop ro.product.device
adb -s "$SERIAL" install -r build/portal/OpenStation-SberPortal-2.0.12.apk
adb -s "$SERIAL" shell pm grant com.openstation.launcher.sberportal android.permission.RECORD_AUDIO
```

Если на Портале осталась прежняя связка из двух приложений, остановите и отключите их перед запуском. Сохраняйте их данные для отката. На чистом устройстве этот шаг пропустите.

```bash
adb -s "$SERIAL" shell pm disable-user --user 0 com.openstation.launcher
adb -s "$SERIAL" shell pm disable-user --user 0 local.openstation.sberportal.runtime
```

Запустите приложение, завершите настройку на сенсорном экране и при необходимости выберите OpenStation домашним экраном.

```bash
MAIN=com.openstation.launcher.sberportal/com.openstation.launcher.MainActivity
adb -s "$SERIAL" shell am start -W -n "$MAIN"
adb -s "$SERIAL" shell cmd package set-home-activity --user 0 "$MAIN"
```

## Пульт и диагностика

По умолчанию пульт доступен на самом устройстве. Для подключения с компьютера выполните `adb -s "$SERIAL" forward tcp:63727 tcp:8080` и откройте [веб-пульт](http://127.0.0.1:63727/). После разрыва ADB повторите проброс порта. При обновлении приложения перезагрузите страницу.

В разделе «Состояние СберПортала» карта определяется по списку ALSA с исключением Loopback, микрофон проверяется по свежим аудиокадрам, а аудиовыход — по успешной записи в AAudio. До первой записи аудиовыход остаётся в ожидании. Получение данных Android не гарантирует слышимый звук из динамиков. Наличие дисплея и датчика освещения проверяется при запуске службы через Android. Отчёт доступен по пути `/api/system/health`.

### Музыка по Bluetooth

Во время воспроизведения запустите `portal/bluetooth-audio.sh "$SERIAL"`. Команда показывает согласованный кодек активного канала AVDTP, частоты потока Bluetooth и выхода Android, режим моно и эффекты аудиосессий. Нужен только ADB. Скрипт не меняет настройки и не записывает звук.

На проверенном СберПортале с Android 9 штатный эффект YDA193 активен на сессии Bluetooth. В этот момент общий эквалайзер OpenStation на сессии 0 приостанавливается. В выводе AudioFlinger этого устройства активный эффект имеет состояние `003`, неактивный — `000`. Поэтому выбранный в пульте пресет сам по себе не подтверждает обработку Bluetooth. Разовая проверка с отдельным эффектом на сессии Bluetooth прошла успешно. Права на чтение системной диагностики приложению не нужны и при обычной установке не выдаются.

## Обновление и откат

Для обновления используйте `adb install -r` с указанием устройства и APK с той же подписью. Не очищайте данные приложения. Если нужно вернуть прежнюю установку из двух приложений и оба пакета сохранены, запустите `portal/rollback.sh "$SERIAL"`.

Порт основан на [OpenStation](https://github.com/Olegu621/OPENSTATION) и использует наработки [sberportal-openstation](https://github.com/sber-portal/sberportal-openstation) для экрана и автоматической яркости.
