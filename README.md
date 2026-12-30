# Audio Studio

Аудиоплеер и редактор для Android 8.0 и новее. Интерфейс написан на Kotlin и Jetpack Compose, обработка звука на C++17 с Oboe.

## Сборка

Понадобятся JDK 17, Android SDK 35, NDK 28.2.13676358 и CMake 3.22.1. Укажите путь к SDK через `ANDROID_HOME` или `sdk.dir` в локальном файле `local.properties`.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

Файл `app/build/outputs/apk/debug/app-debug.apk` содержит версии для arm64-v8a и x86_64. Вариант `benchmark` включает оптимизацию R8 и использует локальный отладочный ключ. Для установки обновления нужна та же подпись, что и у установленного приложения.

## Проверка обработки звука

После сборки Android Gradle сохраняет заголовки Oboe в кэше. Запустите тесты на компьютере с компилятором C++17.

```sh
cmake -S app/src/test/cpp -B build/native-tests
cmake --build build/native-tests
ctest --test-dir build/native-tests --output-on-failure
```

## Содержимое репозитория

Ключи подписи, личные медиафайлы, учётные данные и экспортированные журналы храните вне Git. Лицензии сторонних компонентов находятся в [app/src/main/assets/licenses](app/src/main/assets/licenses).
