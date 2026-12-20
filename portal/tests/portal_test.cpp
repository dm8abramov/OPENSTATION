#include "config.hpp"
#include "hw/alsa_card_discovery.hpp"
#include "net/kinopoisk.hpp"
#include "net/portal_airplay.hpp"
#include "portal.hpp"
#include "system/stability.hpp"

#include <cassert>
#include <cstdlib>
#include <iostream>

namespace openstation {
// The test injects deterministic Wikidata responses and never performs a network request.
std::string url_encode(const std::string& value) { return value; }
}

static void check_airplay() {
    using namespace openstation;
    HttpRequest req;
    req.method = "GET";
    req.host = "127.0.0.1:63727";
    std::string action;
    auto launcher = [&](const json::Value& command) {
        assert(command.obj_val.size() == 3);
        assert(command.get("cmd")->as_str() == "portal_airplay");
        assert(command.get("token")->as_str() == "session");
        action = command.get("action")->as_str();
        return HttpResponse::json("{}");
    };
    auto call = [&] { return portal::airplay_request(req, "session", launcher).status; };
    assert(call() == 200 && action == "status");
    req.method = "POST";
    req.body = R"({"receiver":"airplay","action":"start","cmd":"launch","token":"ignored"})";
    assert(call() == 403);
    req.content_type = "application/json";
    req.origin = "https://example.com";
    assert(call() == 403);
    req.origin = "http://" + req.host;
    assert(call() == 200 && action == "start");
    req.body = R"({"receiver":"airplay","action":"stop"})";
    assert(call() == 200 && action == "stop");
    action.clear();
    assert(portal::airplay_request(req, nullptr, launcher).status == 503);
    for (auto body : {"{}", "broken", R"({"receiver":"airplay","action":"install"})",
                      R"({"receiver":"spotify","action":"start"})"}) {
        req.body = body;
        assert(call() == 400 && action.empty());
    }
}

static void check_portal_health() {
    using namespace openstation;
    const std::string loopback = " 0 [Loopbacksync   ]: Loopback - Loopback\n";
    assert(!hw::find_primary_hw_card(hw::parse_asound_cards(loopback)));
    auto card = hw::find_primary_hw_card(hw::parse_asound_cards(
        loopback + " 1 [AMLAUGESOUND   ]: AML-AUGESOUND - AML-AUGESOUND\n"));
    assert(card && card->index == 1);
    stability::Snapshot s;
    s.sound_card = card.has_value();
    s.capturing = s.lux_valid = s.screen = s.booted = s.launcher = true;
    s.frame_age = 1;
    s.ti = true; // Presence of a codec alone does not imply a Max mixer.
    auto report = stability::portal_report(s, "test");
    assert(report["format"].as_str() == "openstation-sberportal-health-v1");
    assert(!report.get("ti") && !report.get("revision") && !report["retries"].get("screen"));
    auto checks = report["checks"];
    for (auto key : {"amplifiers", "screen", "ring", "ota", "zigbee"}) assert(!checks.get(key));
    for (auto key : {"soundCard", "display", "light"}) assert(checks[key].as_str() == "detected");
    assert(checks["microphone"].as_str() == "ok" && checks["launcher"].as_str() == "ok");
    assert(checks["playback"].as_str() == "untested");
    s.output_written = true;
    s.frame_age = 6;
    checks = stability::portal_report(s, "test")["checks"];
    assert(checks["microphone"].as_str() == "no_frames" && checks["playback"].as_str() == "ok");
    s.output_error = s.input_error = true;
    s.sound_card = s.lux_valid = s.screen = false;
    checks = stability::portal_report(s, "test")["checks"];
    for (auto key : {"soundCard", "display", "light"}) assert(checks[key].as_str() == "missing");
    for (auto key : {"microphone", "playback"}) assert(checks[key].as_str() == "aaudio_error");
    s.muted = true;
    assert(stability::portal_report(s, "test")["checks"]["microphone"].as_str() == "muted");
    assert(stability::report(s, "test")["checks"]["amplifiers"].as_str() == "no_card");
}

int main() {
    using namespace openstation;
    static_assert(portal::enabled);
    check_portal_health();
    check_airplay();
    unsetenv("OPENSTATION_LAN");
    assert(!portal::lan_remote());
    setenv("OPENSTATION_LAN", "1", 1);
    assert(portal::lan_remote());
    setenv("OPENSTATION_INSTALL_ID", "123456abcdef", 1);
    DaemonConfig cfg;
    cfg.sanitize_and_validate();
    assert(!cfg.mqtt.enabled && !cfg.wyoming.enabled);
    assert(cfg.mqtt.base_topic == "openstation/sberportal_123456abcdef");
    setenv("OPENSTATION_INSTALL_ID", "abcdef123456", 1);
    assert(DaemonConfig{}.mqtt.base_topic != cfg.mqtt.base_topic);
    auto patch = [&](const std::string& data) {
        json::Value value;
        assert(json::Parser::parse(data, value));
        cfg.from_json(value);
        cfg.sanitize_and_validate();
    };
    patch(R"({"webPort":9000,"ota":{"autoCheck":true,"repo":"test/test","syncBootanimation":true},
             "network":{"wifiAdbEnabled":true,"autoDns":true},"assistant":{"agentMode":true},
             "zigbee":{"enabled":true},"audio":{"captureMode":"alsa_16ch","outputRoute":"hdmi"},
             "mqtt":{"host":"one","password":"example","baseTopic":"openstation/station_max"},
             "homeAssistant":{"url":"http://one.local","token":"example"}})");
    assert(!cfg.ota.auto_check && !cfg.ota.sync_bootanimation && cfg.ota.repo.empty());
    assert(!cfg.network.auto_dns && !cfg.network.wifi_adb_enabled && !cfg.zigbee.enabled);
    assert(!cfg.assistant.agent_mode && cfg.web_port == 8080);
    assert(cfg.audio.capture_mode == "aaudio" && cfg.audio.output_route == "speakers");
    assert(cfg.mqtt.base_topic == "openstation/sberportal_abcdef123456");
    assert(cfg.mqtt.password == "example" && cfg.home_assistant.token == "example");
    patch(R"({"mqtt":{"host":"two"},"homeAssistant":{"url":"http://two.local"}})");
    assert(cfg.mqtt.password.empty() && cfg.home_assistant.token.empty());
    for (auto path : {"/api/ota/status","/api/ha/local","/api/zigbee/devices","/api/system/wifi_adb","/api/remote/cec"})
        assert(portal::unsupported_path(path));
    assert(!portal::unsupported_path("/api/status"));
    assert(portal::unsupported_tool("shell_exec") && !portal::unsupported_tool("ha_get_states"));
    int calls = 0;
    auto id = portal::film_id("Film", [&](const std::string& url) {
        if (++calls == 1) return R"({"query":{"search":[{"title":"Q42"}]}})";
        assert(url.find("entity=Q42") != std::string::npos);
        return R"({"claims":{"P2603":[{"mainsnak":{"datavalue":{"value":"409424"}}}]}})";
    });
    assert(id == "409424" && calls == 2);
    assert(portal::film_id("Film", [](const auto&) { return "invalid"; }).empty());
    assert(!portal::numeric_id("12/34"));
    std::cout << "SberPortal health, configuration, API and Kinopoisk checks passed\n";
}
