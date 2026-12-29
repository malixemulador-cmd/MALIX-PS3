# App Android (MALIX-PS3)

Interface em Kotlin. O núcleo é a biblioteca Rust `malix-android-bridge`, chamada pela camada JNI em `app/src/main/cpp/jni_bridge.c`.

**Estado:** fontes escritos, ainda não compilados. O build exige o NDK e o target Android.

## Build

1. Instale o target e o `cargo-ndk`:

   ```
   rustup target add aarch64-linux-android
   cargo install cargo-ndk
   ```

2. Gere a biblioteca Rust para 64 bits ARM dentro de `jniLibs`:

   ```
   cargo ndk -t arm64-v8a -o android/app/src/main/jniLibs build --release -p malix-android-bridge
   ```

3. Abra a pasta `android/` no Android Studio, ou rode `./gradlew assembleDebug` nela.

## Requisitos

- Android 8.0 (API 26) ou superior.
- Apenas `arm64-v8a`.
- NDK e CMake instalados pelo Android Studio.
