cmake_minimum_required(VERSION 3.22.1)
project(fileflow_ncnn LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Support both extracted archive structures:
#   app/src/main/cpp/ncnn-android-vulkan/<ABI>/lib/cmake/ncnn
#   app/src/main/cpp/ncnn-android-vulkan/ncnn-20240820-android-vulkan/<ABI>/lib/cmake/ncnn
set(NCNN_BASE "${CMAKE_SOURCE_DIR}/ncnn-android-vulkan")
if(EXISTS "${NCNN_BASE}/${ANDROID_ABI}/lib/cmake/ncnn")
    set(ncnn_DIR "${NCNN_BASE}/${ANDROID_ABI}/lib/cmake/ncnn")
elseif(EXISTS "${NCNN_BASE}/ncnn-20240820-android-vulkan/${ANDROID_ABI}/lib/cmake/ncnn")
    set(ncnn_DIR "${NCNN_BASE}/ncnn-20240820-android-vulkan/${ANDROID_ABI}/lib/cmake/ncnn")
else()
    message(FATAL_ERROR "NCNN Android Vulkan SDK not found under ${NCNN_BASE} for ABI ${ANDROID_ABI}")
endif()

find_package(ncnn REQUIRED)

add_library(fileflow_ncnn SHARED ncnn_bridge.cpp)

target_compile_options(fileflow_ncnn PRIVATE -O3 -fvisibility=hidden)

target_link_libraries(
    fileflow_ncnn
    ncnn
    android
    log
    jnigraphics
    vulkan
)
