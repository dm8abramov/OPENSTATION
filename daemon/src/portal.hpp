#pragma once

#include <cstdlib>
#include <string>
#include <string_view>

namespace openstation::portal {
#ifdef OPENSTATION_SBERPORTAL
inline constexpr bool enabled = true;
#else
inline constexpr bool enabled = false;
#endif

inline bool env_flag(const char* name) {
    const char* value = std::getenv(name);
    return value && std::string_view(value) == "1";
}

inline bool lan_remote() {
    return !enabled || env_flag("OPENSTATION_LAN");
}

// The launcher persists a random installation ID. Never send the Android ID to the broker.
inline std::string id() {
    const char* raw = std::getenv("OPENSTATION_INSTALL_ID");
    const std::string suffix = raw ? raw : "";
    if (suffix.size() != 12 || suffix.find_first_not_of("0123456789abcdef") != std::string::npos)
        return "sberportal";
    return "sberportal_" + suffix;
}

inline bool unsupported_path(std::string_view path) {
    for (auto prefix : {"/api/ota/", "/api/bootanim/", "/api/misc/", "/api/zigbee/",
                        "/api/led/", "/api/leds/", "/api/screen/", "/api/ha/local",
                        "/api/system/wifi_adb", "/api/system/ime", "/api/system/time/sync",
                        "/api/system/dns", "/api/system/reboot", "/api/system/restart_daemon",
                        "/api/system/startup_show", "/api/remote/", "/api/assistant/agent_mode",
                        "/api/audio/route", "/api/apps/install", "/api/apps/uninstall"})
        if (path.find(prefix) == 0) return true;
    return false;
}

inline bool unsupported_tool(std::string_view tool) {
    for (auto name : {"shell_exec", "adb_exec", "set_led_ring", "set_led_screen", "look_at_screen",
                      "show_screen_banner", "tv_hdmi_cec", "set_audio_route", "device_power",
                      "type_text", "remote_control", "draw_led_icon", "manage_apps", "set_styles"})
        if (tool == name) return true;
    return tool.find("zigbee_") == 0;
}
} // namespace openstation::portal
