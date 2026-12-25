# ------------------------------------------------------------------------
# 名称：ember-core-sources.cmake
# 说明：Web 与安卓共用的「核心源码排除清单」（第三方全栈审核 P3-9）。
#
#   P3-9 原问题：ember-web/CMakeLists.txt 与
#   ember-android/app/src/main/cpp/CMakeLists.txt 各自维护一份 28/27 条的排除清单，
#   靠人工抄写保持一致。两边一旦不同步（加了新文件只改一边），
#   产物会在没人察觉的情况下分叉，且 CMake 只报「符号未定义」之类的下游错误。
#
#   现在清单只在这里定义一份，两端 include 后按需追加各自平台的差异项：
#
#       include(${EMBER_CORE}/cmake/ember-core-sources.cmake)
#       # 两端共同排除的都在 EMBER_COMMON_EXCLUDED_SOURCES 里
#       set(MY_EXCLUDED ${EMBER_COMMON_EXCLUDED_SOURCES})
#       # 平台差异项在此追加（目前只有 Web 排除 miniaudio-output）
#
#   使用前提：调用方已定义 EMBER_CORE（= .../ember/core）。
# ------------------------------------------------------------------------

if(NOT DEFINED EMBER_CORE)
  message(FATAL_ERROR "ember-core-sources.cmake 需要先定义 EMBER_CORE")
endif()

# Web 与安卓共同不编译的桌面端实现。
#   miniaudio-capture / miniaudio-device-id 声卡采集
#   disk-tape-store        磁带声音解码，需要 FFmpeg（第三方库里没有 Web/安卓版本）
#   debug-text-file-writer 往本机文件写调试日志
#   tcp-socket/websocket   本机 TCP 调试服务与 WebSocket 服务端
#   thread-pool            线程池，Web 版单线程跑；安卓走 JNI 单线程
#   debug-host/server/session  调试服务
#   media-manager          软驱/磁带管理，依赖本机文件与后台线程
#   simulation-runtime     后台模拟线程（Web 版没有，安卓走自己的线程）
#   audio-capture* / audio-device-list / audio-endpoints / process-loopback-capture
#                          磁带机声卡采集
#   infra/devices/*        设备接入（声卡采集、磁带回放）
#   modules/devices        设备接入串进模块装配层
#   core + module-list + modules/*  模块装配层（Web/安卓都用 Machine 层直接装配）
#
# ⚠️ 平台差异项（不在本清单里，由调用方自行追加）：
#   - miniaudio-output.cpp：**安卓要编译**（用 miniaudio 的 AAudio 后端做输出），
#     **Web 排除**（Web 用 Web Audio API）。
set(EMBER_COMMON_EXCLUDED_SOURCES
  ${EMBER_CORE}/src/platform/audio/miniaudio-capture.cpp
  ${EMBER_CORE}/src/platform/audio/miniaudio-device-id.hpp
  ${EMBER_CORE}/src/platform/audio/audio-capture-open.cpp
  ${EMBER_CORE}/src/platform/audio/audio-device-list.cpp
  ${EMBER_CORE}/src/platform/audio/audio-endpoints.cpp
  ${EMBER_CORE}/src/platform/audio/process-loopback-capture.cpp
  ${EMBER_CORE}/src/infra/devices/capture-tape-source.cpp
  ${EMBER_CORE}/src/infra/devices/platform-audio-device-catalog.cpp
  ${EMBER_CORE}/src/infra/devices/playback-tape-sink.cpp
  ${EMBER_CORE}/src/infra/devices/json-attachment-store.cpp
  ${EMBER_CORE}/src/bootstrap/modules/devices.cpp
  ${EMBER_CORE}/src/infra/media/disk-tape-store.cpp
  ${EMBER_CORE}/src/infra/output/debug-text-file-writer.cpp
  ${EMBER_CORE}/src/platform/network/tcp-socket.cpp
  ${EMBER_CORE}/src/platform/network/websocket.cpp
  ${EMBER_CORE}/src/platform/threading/thread-pool.cpp
  ${EMBER_CORE}/src/infra/debug/debug-host.cpp
  ${EMBER_CORE}/src/infra/debug/debug-server.cpp
  ${EMBER_CORE}/src/infra/debug/debug-session.cpp
  ${EMBER_CORE}/src/logic/media/media-manager.cpp
  ${EMBER_CORE}/src/logic/runtime/simulation-runtime.cpp
  ${EMBER_CORE}/src/bootstrap/core.cpp
  ${EMBER_CORE}/src/bootstrap/module-list.cpp
  ${EMBER_CORE}/src/bootstrap/modules/output.cpp
  ${EMBER_CORE}/src/bootstrap/modules/media.cpp
  ${EMBER_CORE}/src/bootstrap/modules/debug.cpp
  ${EMBER_CORE}/src/bootstrap/modules/runtime.cpp)

# ---------------------------------------------------------------- 平台差异项

# Web 额外排除：Web 版的音频输出走 Web Audio API，不用 miniaudio 播放设备。
set(EMBER_WEB_EXTRA_EXCLUDED_SOURCES
  ${EMBER_CORE}/src/platform/audio/miniaudio-output.cpp)

# 安卓额外排除：目前没有（安卓保留 miniaudio-output.cpp 做 AAudio 输出）。
set(EMBER_ANDROID_EXTRA_EXCLUDED_SOURCES)
