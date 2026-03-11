cmake_minimum_required(VERSION 3.22.1)
project("pocketlinux")

add_library(
    pocketlinux-pty
    SHARED
    pty_helper.c
)

find_library(log-lib log)

target_link_libraries(
    pocketlinux-pty
    ${log-lib}
)
