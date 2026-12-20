#pragma once

// Shared by classic and AirPlay 2 RTSP. Shairport normally cancels and
// joins the previous RTSP thread under principal_conn_lock. On Android that
// thread needs the very same lock to finish. Wake its socket instead, and let
// the owner tear down its player and RTP sockets before granting the next SETUP.
#include <time.h>

static pthread_mutex_t handoff_mutex = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t player_released = PTHREAD_COND_INITIALIZER;
static unsigned long latest_setup;
static int owner_socket = -1;

static int portal_claim_player(rtsp_conn_info *conn) {
  // The reader can close its fd on EOF before finishing cleanup. Hold a
  // separate reference so shutdown can never touch a recycled descriptor.
  int fd = fcntl(conn->fd, F_DUPFD_CLOEXEC, 0);
  if (fd < 0)
    return 0;

  pthread_mutex_lock(&handoff_mutex);
  const unsigned long ticket = ++latest_setup;
  const int switching = owner_socket >= 0;
  if (switching && config.allow_session_interruption) {
    struct timespec deadline;
    clock_gettime(CLOCK_MONOTONIC, &deadline);
    deadline.tv_sec += 2;
    shutdown(owner_socket, SHUT_RDWR);
    while (owner_socket >= 0 && ticket == latest_setup) {
      if (pthread_cond_timedwait_monotonic_np(&player_released, &handoff_mutex, &deadline))
        break;
    }
  }

  // Never run the upstream cancel/join path. A newer simultaneous SETUP wins.
  int acquired = ticket == latest_setup && owner_socket < 0 &&
                 get_play_lock(conn, 0) == play_lock_acquired_without_breaking_in;
  if (acquired) {
    owner_socket = fd;
    if (!switching)
      resetFreeUDPPort();
  } else {
    close(fd);
  }
  pthread_mutex_unlock(&handoff_mutex);
  return acquired;
}

static void portal_release_player(rtsp_conn_info *conn) {
  pthread_mutex_lock(&handoff_mutex);
  if (principal_conn == conn) {
    release_play_lock(conn);
    close(owner_socket);
    owner_socket = -1;
    pthread_cond_broadcast(&player_released);
  }
  pthread_mutex_unlock(&handoff_mutex);
}
