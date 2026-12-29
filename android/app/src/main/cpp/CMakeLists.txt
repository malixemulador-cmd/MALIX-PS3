cmake_minimum_required(VERSION 3.22)
project(malix_jni C)

# A biblioteca Rust (libmalix_android_bridge.so) é gerada pelo cargo-ndk e colocada em jniLibs.
add_library(malix_android_bridge SHARED IMPORTED)
set_target_properties(malix_android_bridge PROPERTIES
    IMPORTED_LOCATION "${CMAKE_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}/libmalix_android_bridge.so")

# Camada JNI fina: traduz as chamadas do Kotlin para as funções malix_* da ponte.
add_library(malix_jni SHARED jni_bridge.c)
target_link_libraries(malix_jni malix_android_bridge log)
