#pragma once
#include "rtsp.h"

enum portal_media_kind {
  PORTAL_BEGIN = 1, PORTAL_END, PORTAL_PLAY, PORTAL_PAUSE, PORTAL_INFO, PORTAL_DMAP, PORTAL_ART
};
void portal_media_event(int session, int kind, const void *payload, size_t length);
void portal_begin(rtsp_conn_info *conn);
void portal_command(rtsp_conn_info *conn, rtsp_message *req);
