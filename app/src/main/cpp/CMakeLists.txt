cmake_minimum_required(VERSION 3.22.1)
project(wlbridge C)

add_library(wlbridge SHARED wlbridge.c)

find_library(log-lib log)
find_library(android-lib android)

target_link_libraries(wlbridge ${log-lib} ${android-lib})
target_compile_options(wlbridge PRIVATE -pthread)
