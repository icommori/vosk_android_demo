cmake_minimum_required(VERSION 3.22)
project(usb_isoc)

add_library(usb_isoc SHARED usb_isoc.cpp)
target_link_libraries(usb_isoc android log)
