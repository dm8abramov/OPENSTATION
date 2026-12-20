#pragma once
#include <errno.h>
#include <fcntl.h>
#include <grp.h>
#include <stdio.h>
#include <time.h>
#include <stdlib.h>
#include <sys/prctl.h>
#include <sys/stat.h>
#include <unistd.h>

#define PORTAL_PTP_DIR "/data/user/0/com.openstation.launcher.sberportal/files/ptp"
#define PORTAL_LEASE PORTAL_PTP_DIR "/external"

// This binary is shipped with OpenStation only. If root was needed to bind
// UDP 319 and 320, stop running as root before touching shared files or
// consuming any network data. Never take a uid or path from an RTSP client.
static void portal_clock_init(void) {
  const char *app = "/data/user/0/com.openstation.launcher.sberportal";
  if (geteuid() == 0) {
    struct stat st;
    const gid_t inet = 3003; // AID_INET
    if (lstat(app, &st) || !S_ISDIR(st.st_mode) || st.st_uid < 10000 || st.st_uid >= 20000 ||
        setgroups(1, &inet) || setresgid(st.st_uid, st.st_uid, st.st_uid) ||
        setresuid(st.st_uid, st.st_uid, st.st_uid))
      _exit(1);
  }
  if (getuid() == 0 || geteuid() == 0 || prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0))
    _exit(1);
  // A private directory, inaccessible to other apps, also works on Android 9.
  if ((mkdir(PORTAL_PTP_DIR, 0700) && errno != EEXIST) ||
      setenv("NQPTP_SHM_DIRECTORY", PORTAL_PTP_DIR, 1))
    _exit(1);
}

// On a Portal with root ADB but no su executable, the owner can start this
// same helper from the installed APK. An app heartbeat bounds its lifetime.
static void portal_clock_publish(void) {
  // Keep the lock until process exit. The app can detect the owner even
  // across SELinux domains, and a crash cannot leave a live-looking lease.
  int fd = open(PORTAL_LEASE ".tmp", O_WRONLY | O_CREAT | O_TRUNC | O_NOFOLLOW, 0600);
  struct flock lock = {.l_type = F_WRLCK, .l_whence = SEEK_SET, .l_len = 0};
  if (fd < 0 || fcntl(fd, F_SETLK, &lock) || dprintf(fd, "%d\n", (int)getpid()) < 0 ||
      rename(PORTAL_LEASE ".tmp", PORTAL_LEASE))
    _exit(1);
}

static int portal_clock_expired(void) {
  static time_t last_check;
  static time_t last_heartbeat;
  static struct timespec modified;
  struct timespec now;
  clock_gettime(CLOCK_MONOTONIC, &now);
  if (now.tv_sec == last_check)
    return 0;
  last_check = now.tv_sec;
  struct stat st;
  if (stat(PORTAL_LEASE, &st))
    return 1;
  if (st.st_mtim.tv_sec != modified.tv_sec || st.st_mtim.tv_nsec != modified.tv_nsec) {
    modified = st.st_mtim;
    last_heartbeat = now.tv_sec;
  }
  return now.tv_sec - last_heartbeat >= 120;
}
