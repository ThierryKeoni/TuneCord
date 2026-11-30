cmake_minimum_required(VERSION 3.22.1)
project(tunecord_bridge CXX)

add_library(tunecord_bridge SHARED tunecord_bridge.cpp)
find_library(log-lib log)
target_link_libraries(tunecord_bridge ${log-lib})

option(TUNECORD_HAS_SDK "Link Discord's Social SDK" OFF)
set(DISCORD_SDK_DIR "" CACHE PATH "Unpacked discord_partner_sdk.aar (from Gradle)")
if(TUNECORD_HAS_SDK)
    set(_mod "${DISCORD_SDK_DIR}/prefab/modules/discord_partner_sdk")
    set(_so "${_mod}/libs/android.${ANDROID_ABI}/libdiscord_partner_sdk.so")
    if(NOT EXISTS "${_mod}/include/discordpp.h" OR NOT EXISTS "${_so}")
        message(FATAL_ERROR "Discord SDK not found in ${DISCORD_SDK_DIR} (is app/libs/discord_partner_sdk.aar the real SDK?)")
    endif()
    add_library(discord_partner_sdk SHARED IMPORTED)
    set_target_properties(discord_partner_sdk PROPERTIES
        IMPORTED_LOCATION "${_so}"
        INTERFACE_INCLUDE_DIRECTORIES "${_mod}/include")
    target_link_libraries(tunecord_bridge discord_partner_sdk)
    target_compile_definitions(tunecord_bridge PRIVATE TUNECORD_HAS_SDK=1)
endif()
