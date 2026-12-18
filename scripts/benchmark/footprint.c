// Samples the physical footprint (the "Memory" value in Xcode) of a process every 2 ms.
// Usage: footprint <pid> > samples.txt   Output lines: <unix time in ms> <bytes>
#include <libproc.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/resource.h>
#include <sys/time.h>
#include <unistd.h>

int main(int argc, char **argv) {
  if (argc != 2) {
    fprintf(stderr, "usage: footprint <pid>\n");
    return 1;
  }
  pid_t pid = (pid_t)atoi(argv[1]);
  struct rusage_info_v4 info;
  while (proc_pid_rusage(pid, RUSAGE_INFO_V4, (rusage_info_t *)&info) == 0) {
    struct timeval now;
    gettimeofday(&now, NULL);
    printf("%.1f %llu\n", now.tv_sec * 1000.0 + now.tv_usec / 1000.0, info.ri_phys_footprint);
    fflush(stdout);
    usleep(2000);
  }
  return 0;
}
