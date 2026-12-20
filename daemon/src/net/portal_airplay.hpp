#pragma once

#include "utils/json_min.hpp"
#include "web/http_ws_server.hpp"

namespace openstation::portal {

// Only the bundled launcher may operate the Portal receiver. Never forward a
// client-provided command or run the Max installer on this device.
template <typename Send>
HttpResponse airplay_request(const HttpRequest& req, const char* token, Send send) {
    std::string action = "status";
    if (req.method == "POST") {
        const bool json_request = req.content_type == "application/json" ||
                                  req.content_type.rfind("application/json;", 0) == 0;
        if (!json_request || (!req.origin.empty() && req.origin != "http://" + req.host &&
                              req.origin != "https://" + req.host))
            return HttpResponse::json(R"({"error":"Откройте веб-пульт напрямую"})", 403);
        json::Value input;
        if (req.body.size() > 512 || !json::Parser::parse(req.body, input) ||
            !input.is_obj() || input["receiver"].as_str() != "airplay")
            return HttpResponse::json(R"({"error":"Неизвестный приёмник"})", 400);
        action = input["action"].as_str();
        if (action != "start" && action != "stop")
            return HttpResponse::json(R"({"error":"Неизвестная команда AirPlay"})", 400);
    } else if (req.method != "GET") {
        return HttpResponse::json("{}", 405);
    }
    if (!token || !*token) return HttpResponse::json(R"({"error":"Обновите лаунчер"})", 503);
    auto cmd = json::Value::make_obj();
    cmd["cmd"] = json::Value::make_str("portal_airplay");
    cmd["action"] = json::Value::make_str(action);
    cmd["token"] = json::Value::make_str(token);
    return send(cmd);
}

} // namespace openstation::portal
