// The Google Play AVD cannot bind low ports. Remap only the emulator helper's
// local PTP listeners, preserving the upstream packet types and clock logic.
#include <netinet/in.h>
#include <sys/socket.h>
#include <string.h>

int __real_bind(int fd, const struct sockaddr *addr, socklen_t len);
int __wrap_bind(int fd, const struct sockaddr *addr, socklen_t len) {
  struct sockaddr_storage local;
  if (len <= sizeof(local) && (addr->sa_family == AF_INET || addr->sa_family == AF_INET6)) {
    memcpy(&local, addr, len);
    in_port_t *port = addr->sa_family == AF_INET ? &((struct sockaddr_in *)&local)->sin_port
                                                 : &((struct sockaddr_in6 *)&local)->sin6_port;
    if (ntohs(*port) == 319 || ntohs(*port) == 320) {
      *port = htons(ntohs(*port) + 10000);
      return __real_bind(fd, (struct sockaddr *)&local, len);
    }
  }
  return __real_bind(fd, addr, len);
}

// The test clock on the Mac also uses unprivileged ports.
ssize_t __real_recvmsg(int fd, struct msghdr *msg, int flags);
ssize_t __wrap_recvmsg(int fd, struct msghdr *msg, int flags) {
  ssize_t n = __real_recvmsg(fd, msg, flags);
  if (n > 0 && msg->msg_name && msg->msg_namelen >= sizeof(struct sockaddr_in)) {
    struct sockaddr_in *src = msg->msg_name;
    if (src->sin_family == AF_INET) {
      unsigned port = ntohs(src->sin_port);
      if (port == 11319 || port == 11320)
        src->sin_port = htons(port - 11000);
    }
  }
  return n;
}
