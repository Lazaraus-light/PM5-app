cmake_minimum_required(VERSION 3.22)
project(pm5app_native C)

# JNI for com.termux.terminal.JNI (pty + subprocess), replacing the prebuilt
# libtermux.so from the terminal-emulator AAR, which is not 16 KB aligned.
add_library(termux SHARED termux.c)
target_link_options(termux PRIVATE "-Wl,-z,max-page-size=16384")
