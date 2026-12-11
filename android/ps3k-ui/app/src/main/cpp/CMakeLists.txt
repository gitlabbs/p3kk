cmake_minimum_required(VERSION 3.10)
# The JNI GLUE, not the emulator core. Produces libps3k-jni.so, which
# System.loadLibrary("ps3k-jni") brings up; it then dlopen()s the core
# (libps3k-core.so, shipped as a prebuilt in jniLibs) and forwards to its
# _ps3k_* entry points.
project("ps3k-jni")

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_POSITION_INDEPENDENT_CODE on)

add_library(${CMAKE_PROJECT_NAME} SHARED native-lib.cpp)

target_link_libraries(${CMAKE_PROJECT_NAME}
    android
    log
    # Remote play: hardware frames reach the video encoder as EGL images of AHardwareBuffers.
    EGL
    GLESv2
)
