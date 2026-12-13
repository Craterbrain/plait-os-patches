/*
 * SPDX-FileCopyrightText: PlaitOS
 * SPDX-License-Identifier: Apache-2.0
 *
 * plait-capture: reads the packets on one network interface and hands them to Plait Broker as a pcap stream, for
 * Scan's packet capture. It does nothing else, so the only privileged code is this file: no parsing, no filtering, no
 * files. init starts it as nobody with CAP_NET_RAW alone, in its own SELinux domain (sepolicy/), and creates its
 * socket /dev/socket/plait_capture for the shell group, which Plait Broker runs in.
 *
 * A client sends one line, "capture INTERFACE SNAPLEN", and gets a pcap file that ends when either side closes.
 * Errors come back as a line that starts with "error: " instead.
 */
#define _GNU_SOURCE
#include <arpa/inet.h>
#include <ctype.h>
#include <errno.h>
#include <linux/if_ether.h>
#include <linux/if_packet.h>
#include <net/if.h>
#include <net/if_arp.h>
#include <poll.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <sys/uio.h>
#include <sys/un.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

#ifdef PLAIT_CAPTURE_STANDALONE /* tests off the phone: makes its own socket at argv[1] */
static int control_socket(const char *path) {
    struct sockaddr_un a = {.sun_family = AF_UNIX};
    strncpy(a.sun_path, path, sizeof a.sun_path - 1);
    unlink(path);
    int s = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    return s < 0 || bind(s, (struct sockaddr *)&a, sizeof a) ? -1 : s;
}
#else
#include <cutils/sockets.h>
static int control_socket(const char *unused) {
    (void)unused;
    return android_get_control_socket("plait_capture");
}
#endif

#define MAX_CLIENTS 2
#define MAX_PACKET (256 * 1024)
#define SHELL_UID 2000

/* DLT values of the pcap format */
#define LINK_ETHERNET 1
#define LINK_RAW_IP 101

struct file_header {
    uint32_t magic;
    uint16_t major, minor;
    uint32_t zone, sigfigs, snaplen, link;
};
struct packet_header {
    uint32_t seconds, nanoseconds, stored, length;
};

static unsigned char packet[MAX_PACKET];

static void fail(int client, const char *what) {
    char line[160];
    int n = snprintf(line, sizeof line, "error: %s\n", what);
    if (n > 0) (void)!write(client, line, (size_t)n < sizeof line ? (size_t)n : sizeof line - 1);
}

/* The whole of both parts, or -1 once the client is gone. */
static int send_all(int client, struct iovec *part, int count) {
    while (count > 0) {
        ssize_t n = writev(client, part, count);
        if (n < 0) {
            if (errno == EINTR) continue;
            return -1;
        }
        while (count > 0 && (size_t)n >= part->iov_len) {
            n -= (ssize_t)part->iov_len;
            part++;
            count--;
        }
        if (count > 0) {
            part->iov_base = (char *)part->iov_base + n;
            part->iov_len -= (size_t)n;
        }
    }
    return 0;
}

/* A packet socket on the interface; *hardware gets its ARPHRD_* type. */
static int open_packets(int type, int index, int *hardware) {
    /* protocol 0 until it is bound, so nothing from another interface is ever queued */
    int s = socket(AF_PACKET, type | SOCK_CLOEXEC, 0);
    if (s < 0) return -1;
    struct sockaddr_ll a = {.sll_family = AF_PACKET, .sll_protocol = htons(ETH_P_ALL), .sll_ifindex = index};
    socklen_t length = sizeof a;
    int size = 8 * 1024 * 1024, on = 1; /* the kernel gives as much of it as it allows */
    setsockopt(s, SOL_SOCKET, SO_RCVBUF, &size, sizeof size);
    setsockopt(s, SOL_SOCKET, SO_TIMESTAMPNS, &on, sizeof on);
    if (bind(s, (struct sockaddr *)&a, sizeof a) || getsockname(s, (struct sockaddr *)&a, &length)) {
        close(s);
        return -1;
    }
    *hardware = a.sll_hatype;
    return s;
}

static void capture(int client, const char *name, uint32_t snaplen) {
    int index = (int)if_nametoindex(name);
    if (index == 0) return fail(client, "no such interface");
    int hardware = 0;
    int s = open_packets(SOCK_DGRAM, index, &hardware);
    if (s < 0) return fail(client, strerror(errno));
    int ethernet = hardware == ARPHRD_ETHER || hardware == ARPHRD_LOOPBACK;
    if (ethernet) { /* with its link header; mobile data and tunnels have none that a reader would know */
        close(s);
        s = open_packets(SOCK_RAW, index, &hardware);
        if (s < 0) return fail(client, strerror(errno));
    }
    struct file_header file = {0xa1b23c4d, 2, 4, 0, 0, snaplen, ethernet ? LINK_ETHERNET : LINK_RAW_IP};
    struct iovec head = {&file, sizeof file};
    if (send_all(client, &head, 1)) return;

    for (;;) {
        struct pollfd wait[2] = {{.fd = s, .events = POLLIN}, {.fd = client, .events = POLLIN | POLLRDHUP}};
        if (poll(wait, 2, -1) < 0) {
            if (errno == EINTR) continue;
            return;
        }
        if (wait[1].revents) return; /* closed, or it wrote something: either way it is done */
        if (wait[0].revents & (POLLERR | POLLHUP | POLLNVAL) && !(wait[0].revents & POLLIN)) return; /* interface gone */

        struct sockaddr_ll from;
        char control[CMSG_SPACE(sizeof(struct timespec)) + 64];
        struct iovec into = {packet, snaplen};
        struct msghdr m = {.msg_name = &from, .msg_namelen = sizeof from, .msg_iov = &into, .msg_iovlen = 1,
                           .msg_control = control, .msg_controllen = sizeof control};
        ssize_t n = recvmsg(s, &m, MSG_TRUNC | MSG_DONTWAIT);
        if (n < 0) {
            if (errno == EAGAIN || errno == EINTR) continue;
            return; /* ENETDOWN: the interface went away */
        }
        struct timespec at = {0};
        for (struct cmsghdr *c = CMSG_FIRSTHDR(&m); c; c = CMSG_NXTHDR(&m, c)) {
            if (c->cmsg_level == SOL_SOCKET && c->cmsg_type == SCM_TIMESTAMPNS) memcpy(&at, CMSG_DATA(c), sizeof at);
        }
        if (at.tv_sec == 0) clock_gettime(CLOCK_REALTIME, &at);
        uint32_t stored = (size_t)n < snaplen ? (uint32_t)n : snaplen;
        struct packet_header h = {(uint32_t)at.tv_sec, (uint32_t)at.tv_nsec, stored, (uint32_t)n};
        struct iovec out[2] = {{&h, sizeof h}, {packet, stored}};
        if (send_all(client, out, 2)) return;
    }
}

static int read_line(int client, char *line, size_t size) {
    size_t have = 0;
    while (have + 1 < size) {
        ssize_t n = read(client, line + have, 1);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return -1;
        if (line[have] == '\n') {
            line[have] = 0;
            return 0;
        }
        have++;
    }
    return -1;
}

static int valid_name(const char *name) {
    size_t n = strlen(name);
    if (n == 0 || n >= IFNAMSIZ) return 0;
    for (; *name; name++) {
        if (!isalnum((unsigned char)*name) && !strchr("_.-", *name)) return 0;
    }
    return 1;
}

static void serve(int client) {
    struct timeval patience = {.tv_sec = 5};
    setsockopt(client, SOL_SOCKET, SO_RCVTIMEO, &patience, sizeof patience);
    char line[128], name[64];
    unsigned snaplen = 0;
    char extra;
    if (read_line(client, line, sizeof line)) return;
    if (sscanf(line, "capture %63s %u%c", name, &snaplen, &extra) != 2 || !valid_name(name)) {
        return fail(client, "usage: capture INTERFACE SNAPLEN");
    }
    if (snaplen < 64) snaplen = 64;
    if (snaplen > MAX_PACKET) snaplen = MAX_PACKET;
    capture(client, name, snaplen);
}

int main(int argc, char **argv) {
    signal(SIGPIPE, SIG_IGN);
    int listener = control_socket(argc > 1 ? argv[1] : NULL);
    if (listener < 0 || listen(listener, 4)) return 1;
    int clients = 0;
    for (;;) {
        int client = accept4(listener, NULL, NULL, SOCK_CLOEXEC);
        while (clients > 0 && waitpid(-1, NULL, WNOHANG) > 0) clients--;
        if (client < 0) {
            if (errno == EINTR || errno == ECONNABORTED) continue;
            return 1;
        }
        struct ucred who;
        socklen_t length = sizeof who;
        if (getsockopt(client, SOL_SOCKET, SO_PEERCRED, &who, &length) || (who.uid != SHELL_UID && who.uid != 0)) {
            close(client);
            continue;
        }
        if (clients >= MAX_CLIENTS) {
            fail(client, "a capture is already running");
            close(client);
            continue;
        }
        pid_t child = fork();
        if (child == 0) {
            close(listener);
            serve(client);
            _exit(0);
        }
        if (child > 0) clients++;
        close(client);
    }
}
