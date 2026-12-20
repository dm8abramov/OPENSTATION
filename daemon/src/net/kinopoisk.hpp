#pragma once

#include "net/http_client.hpp"
#include "utils/json_min.hpp"

// Title lookup adapted from sber-portal/sberportal-openstation @ c8dc5f5.
// A result identifies a card only. Playback and authentication stay in Kinopoisk.
namespace openstation::portal {
inline bool numeric_id(const std::string& id) {
    return !id.empty() && id.size() <= 12 && id.find_first_not_of("0123456789") == std::string::npos;
}

template <class Fetch>
std::string film_id(const std::string& title, Fetch fetch) {
    if (title.empty() || title.size() > 512) return {};
    const std::string api = "https://www.wikidata.org/w/api.php?format=json&action=";
    json::Value search;
    if (!json::Parser::parse(fetch(api + "query&list=search&srlimit=2&srsearch=" +
                                    url_encode(title + " haswbstatement:P2603")), search)) return {};
    const auto* query = search.get("query");
    const auto* hits = query ? query->get("search") : nullptr;
    if (!hits || !hits->is_arr()) return {};
    int left = 2;
    for (const auto& hit : hits->arr_val) {
        if (!left--) break;
        const auto* t = hit.get("title");
        const auto q = t ? t->as_str() : "";
        if (q.empty() || q[0] != 'Q' || !numeric_id(q.substr(1))) continue;
        json::Value result;
        if (!json::Parser::parse(fetch(api + "wbgetclaims&property=P2603&entity=" + q), result)) continue;
        const auto* claims = result.get("claims");
        const auto* entries = claims ? claims->get("P2603") : nullptr;
        if (!entries || !entries->is_arr()) continue;
        for (const auto& claim : entries->arr_val) {
            const json::Value* value = &claim;
            for (auto key : {"mainsnak", "datavalue", "value"})
                if (value) value = value->get(key);
            if (value && numeric_id(value->as_str())) return value->as_str();
        }
    }
    return {};
}
} // namespace openstation::portal
