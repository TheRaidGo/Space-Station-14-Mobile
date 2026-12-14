cmake_minimum_required(VERSION 3.22.1)
project(wlbridge C)

add_library(wlbridge SHARED wlbridge.c wlgl.c)

find_library(log-lib log)
find_library(android-lib android)
find_library(egl-lib EGL)
find_library(gles-lib GLESv2)

target_link_libraries(wlbridge ${log-lib} ${android-lib} ${egl-lib} ${gles-lib})
target_compile_options(wlbridge PRIVATE -pthread)
