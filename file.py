from __future__ import print_function
import os
import sys
import time
import datetime

try:
    LOG_PATH
except NameError:
    LOG_PATH = os.path.join(os.getcwd(), "file.log")

INTERVAL = 60
started = time.time()


def log(message):
    stamp = datetime.datetime.now().isoformat()
    line = "[%s] %s" % (stamp, message)
    try:
        handle = open(LOG_PATH, "a")
        handle.write(line + "\n")
        handle.close()
    except Exception as error:
        print("log write failed: %s" % error)
    print(line)


log("file.py started (24/7 mode, interval=%ds)" % INTERVAL)
count = 0
while True:
    count += 1
    uptime = int(time.time() - started)
    log("heartbeat #%d uptime=%ds" % (count, uptime))
    time.sleep(INTERVAL)
