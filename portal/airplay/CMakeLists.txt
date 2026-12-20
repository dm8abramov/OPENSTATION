cmake_minimum_required(VERSION 3.18)
project(portal_airplay C)
get_filename_component(ROOT "${CMAKE_CURRENT_LIST_DIR}/../.." ABSOLUTE)
set(OUT "${ROOT}/build/portal")
set(SRC "${OUT}/airplay-src")
set(FF "${SRC}/ff-${ANDROID_ABI}")
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

set(POPT "${SRC}/popt/src")
add_library(popt STATIC ${POPT}/popt.c ${POPT}/poptconfig.c ${POPT}/popthelp.c
            ${POPT}/poptint.c ${POPT}/poptparse.c)
target_compile_definitions(popt PRIVATE PACKAGE="popt" POPT_SYSCONFDIR="." HAVE_STPCPY HAVE_STRERROR HAVE_VASPRINTF HAVE_STDALIGN_H)
target_include_directories(popt PUBLIC ${POPT})

set(CONF "${SRC}/libconfig/lib")
add_library(config STATIC ${CONF}/grammar.c ${CONF}/libconfig.c ${CONF}/scanctx.c
            ${CONF}/scanner.c ${CONF}/strbuf.c ${CONF}/strvec.c ${CONF}/util.c ${CONF}/wincompat.c)
target_compile_definitions(config PRIVATE HAVE_NEWLOCALE HAVE_USELOCALE HAVE_FREELOCALE)
target_include_directories(config PUBLIC ${CONF})

# Reuse the daemon's NDK build of Mbed TLS.
set(SYNC "${SRC}/sync")
set(sources shairport.c common.c rtp.c player.c audio.c loudness.c activity_monitor.c
    rtsp.c mdns/mdns.c mdns/mdns_record.c mdns/mdns_record_set.c mdns/mdns_registry.c
    mdns/mdns_services.c utilities/debug.c utilities/network_utilities.c
    utilities/rtsp_message_utilities.c utilities/string_utilities.c utilities/general_utilities.c
    utilities/exit.c android.c audio_aaudio.c)
list(TRANSFORM sources PREPEND "${SYNC}/")
add_library(shairport_sync SHARED ${sources})
target_include_directories(shairport_sync PRIVATE ${CMAKE_CURRENT_LIST_DIR} ${SYNC} ${ROOT}/daemon/third_party/mbedtls/include
                           ${FF} ${SRC}/ffmpeg)
target_compile_definitions(shairport_sync PRIVATE CONFIG_AAUDIO CONFIG_MBEDTLS CONFIG_FFMPEG
                           PACKAGE_VERSION="5.8.2" SYSCONFDIR=".")
target_compile_options(shairport_sync PRIVATE -include utilities/debug.h -Wno-multichar)
target_link_libraries(shairport_sync PRIVATE popt config
    ${OUT}/cmake-${ANDROID_ABI}/mbedtls/library/libmbedcrypto.a
    ${FF}/libavcodec/libavcodec.a ${FF}/libswresample/libswresample.a ${FF}/libavutil/libavutil.a
    log dl m)
target_link_options(shairport_sync PRIVATE "-Wl,--version-script=${CMAKE_CURRENT_LIST_DIR}/jni.map")

# AirPlay 2 is selected at run time, with classic mode on the same engine.
set(AP2 "${SRC}/ap2/${ANDROID_ABI}")
set(ap2_sources remote/remote.c ap2_buffered_audio_processor.c ap2_event_receiver.c ptp-utilities.c
    utilities/buffered_read.c utilities/structured_buffer.c utilities/mod23.c
    utilities/generate_random_uuid.c utilities/generate_device_uuid.c
    pair_ap/pair.c pair_ap/pair_fruit.c pair_ap/pair_homekit.c pair_ap/pair-tlv.c)
list(TRANSFORM ap2_sources PREPEND "${SYNC}/")
target_sources(shairport_sync PRIVATE portal_media.c ${ap2_sources} ${AP2}/plists/get_info_response.c)
target_compile_definitions(shairport_sync PRIVATE CONFIG_AIRPLAY_2 CONFIG_GCRYPT
    HAVE_LIBPLIST_GE_2_7_0 HAVE_LIBPLIST_GE_2_3_0)
target_include_directories(shairport_sync PRIVATE ${AP2} ${AP2}/include)
target_link_libraries(shairport_sync PRIVATE ${AP2}/lib/libplist-2.0.a ${AP2}/lib/libsodium.a
    ${AP2}/lib/libgcrypt.a ${AP2}/lib/libgpg-error.a ${AP2}/lib/libuuid.a)

set(PTP "${AP2}/nqptp")
add_executable(nqptp ${PTP}/nqptp.c ${PTP}/nqptp-clock-sources.c ${PTP}/nqptp-message-handlers.c
    ${PTP}/nqptp-utilities.c ${PTP}/general-utilities.c ${PTP}/debug.c ${PTP}/android-shm-compat.c)
target_include_directories(nqptp PRIVATE ${PTP} ${CMAKE_CURRENT_LIST_DIR})
target_compile_definitions(nqptp PRIVATE VERSION="1.2.9" CONFIG_FOR_LINUX)
target_compile_options(nqptp PRIVATE -include config.h)
if(ANDROID_ABI STREQUAL "arm64-v8a" AND PORTAL_TEST_PTP_PORTS)
    target_sources(nqptp PRIVATE "${ROOT}/portal/tests/ptp_ports.c")
    target_link_options(nqptp PRIVATE "-Wl,--wrap=bind" "-Wl,--wrap=recvmsg")
endif()
