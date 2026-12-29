cmake_minimum_required(VERSION 3.22)
project(malix_jni C)

# A biblioteca Rust (libmalix_android_bridge.so) é gerada pelo cargo-ndk, por ABI.
# Para ABIs sem essa biblioteca (por exemplo, armeabi-v7a), a ponte JNI não é construída:
# o app abre e mostra as telas, mas o núcleo fica indisponível (ver MalixNative.disponivel).
set(MALIX_LIB "${CMAKE_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}/libmalix_android_bridge.so")

if(EXISTS "${MALIX_LIB}")
    add_library(malix_android_bridge SHARED IMPORTED)
    set_target_properties(malix_android_bridge PROPERTIES IMPORTED_LOCATION "${MALIX_LIB}")

    add_library(malix_jni SHARED jni_bridge.c)
    target_link_libraries(malix_jni malix_android_bridge log)
else()
    message(STATUS "malix: sem núcleo Rust para ${ANDROID_ABI}; o app roda só com as telas.")
endif()
