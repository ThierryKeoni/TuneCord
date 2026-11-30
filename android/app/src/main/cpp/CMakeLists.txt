cmake_minimum_required(VERSION 3.22.1)
project(tunecord_bridge CXX)

add_library(tunecord_bridge SHARED tunecord_bridge.cpp)
find_library(log-lib log)
target_link_libraries(tunecord_bridge ${log-lib})

option(TUNECORD_HAS_SDK "Link Discord's Social SDK" OFF)
if(TUNECORD_HAS_SDK)
    find_package(discord_partner_sdk REQUIRED CONFIG)
    target_link_libraries(tunecord_bridge discord_partner_sdk::discord_partner_sdk)
    target_compile_definitions(tunecord_bridge PRIVATE TUNECORD_HAS_SDK=1)
endif()
