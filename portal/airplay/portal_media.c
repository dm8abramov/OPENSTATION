/* Adapt the active Shairport session to the Portal's in-process media UI. */
#include <jni.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include "common.h"
#include "portal_media.h"
#include "remote/remote.h"

#define MAX_ART (2 * 1024 * 1024)
#define NPI "kMRMediaRemoteNowPlayingInfo"

void portal_begin(rtsp_conn_info *conn) {
  const char *id = conn->dacp_id, *remote = conn->dacp_active_remote;
  if (!id || strlen(id) > 16 || strspn(id, "0123456789abcdefABCDEF") != strlen(id)) id = "";
  if (!remote || strlen(remote) > 10 || strspn(remote, "0123456789") != strlen(remote)) remote = "";
  char data[128];
  int len = snprintf(data, sizeof data, "%d\n%s\n%s\n%s", conn->airplay_type == ap_2,
                     conn->client_ip_string, id, remote);
  if (len > 0 && (size_t)len < sizeof data)
    portal_media_event(conn->connection_number, PORTAL_BEGIN, data, len);
}

static int matches(plist_t node, const char *key, const char *expected) {
  plist_t item = plist_dict_get_item(node, key);
  const char *value = item ? plist_get_string_ptr(item, NULL) : NULL;
  return value && !strcmp(value, expected);
}

static void copy_text(plist_t dest, plist_t src, const char *key, const char *name) {
  plist_t item = plist_dict_get_item(src, key);
  uint64_t len = 0;
  if (item && plist_get_string_ptr(item, &len) && len <= 4096)
    plist_dict_set_item(dest, name, plist_copy(item));
}

void portal_command(rtsp_conn_info *conn, rtsp_message *req) {
  if (!req->content || req->contentlength <= 0 || req->contentlength > MAX_ART + 262144) return;
  plist_t root = NULL;
  plist_from_memory(req->content, req->contentlength, &root, NULL);
  if (!root) return;
  const int session = conn->connection_number;
  plist_t params = plist_dict_get_item(root, "params");
  if (params && matches(root, "type", "updateMRNowPlayingInfo")) {
    plist_t info = plist_dict_get_item(params, "params");
    if (info && plist_get_node_type(info) == PLIST_DICT) {
      plist_t out = plist_new_dict();
      if (matches(params, "mergePolicy", "replace"))
        plist_dict_set_item(out, "replace", plist_new_bool(1));
      copy_text(out, info, NPI "Title", "title");
      copy_text(out, info, NPI "Artist", "artist");
      copy_text(out, info, NPI "Album", "album");
      plist_t rate = plist_dict_get_item(info, NPI "PlaybackRate");
      if (rate && (plist_get_node_type(rate) == PLIST_REAL || plist_get_node_type(rate) == PLIST_UINT))
        plist_dict_set_item(out, "rate", plist_copy(rate));
      char *json = NULL;
      uint32_t len = 0;
      if (plist_dict_get_size(out) && plist_to_json(out, &json, &len, 0) == PLIST_ERR_SUCCESS && json)
        portal_media_event(session, PORTAL_INFO, json, len);
      plist_mem_free(json);
      plist_free(out);
      plist_t cover = plist_dict_get_item(info, NPI "ArtworkData");
      uint64_t size = 0;
      const char *bytes = cover ? plist_get_data_ptr(cover, &size) : NULL;
      if (bytes && size <= MAX_ART) portal_media_event(session, PORTAL_ART, bytes, size);
    }
  } else if (params && matches(root, "type", "updateMRPlaybackState")) {
    uint64_t status = 0;
    plist_t state = plist_dict_get_item(params, "mrPlaybackState");
    if (state) plist_get_uint_val(state, &status);
    if (status >= 1 && status <= 3)
      portal_media_event(session, status == 1 ? PORTAL_PLAY : PORTAL_PAUSE, NULL, 0);
  }
  plist_free(root);
}

/* Use Shairport's own event channel and its session lock. A queued button tap must
 * never be delivered to a new sender after handoff. Called off the audio/UI threads. */
extern ssize_t ap2_event_send_simple_modern_media_remote_command(rtsp_conn_info *, unsigned int);
JNIEXPORT jboolean JNICALL Java_com_hkfuertes_shairport_Engine_transport(
    JNIEnv *env, jclass cls, jint session, jint command) {
  (void)env;
  (void)cls;
  if (command != rcsc_pause && command != rcsc_play_pause &&
      command != rcsc_next_item && command != rcsc_previous_item)
    return JNI_FALSE;
  pthread_rwlock_rdlock(&principal_conn_lock);
  rtsp_conn_info *conn = principal_conn;
  int ok = conn && conn->connection_number == session && conn->airplay_type == ap_2 &&
           conn->airplay_gid && conn->event_channel_fd > 0 &&
           ap2_event_send_simple_modern_media_remote_command(conn, command) > 0;
  pthread_rwlock_unlock(&principal_conn_lock);
  return ok ? JNI_TRUE : JNI_FALSE;
}
