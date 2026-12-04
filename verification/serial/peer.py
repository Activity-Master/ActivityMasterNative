"""Start a disposable Linux serial peer and verify one launcher against it."""
import os
import pty
import select
import subprocess
import sys
import tempfile
import threading
import tty


def exchange(command):
    master, slave = pty.openpty()
    try:
        tty.setraw(slave)
        with tempfile.TemporaryFile() as output:
            process = subprocess.Popen(command, env={**os.environ, "CERIAL_PORT_71_DEVICE": os.ttyname(slave)},
                                       stdout=output, stderr=subprocess.STDOUT)
            observed = []
            stop = threading.Event()

            def reply():
                data = b""
                while len(data) < 1024 and not stop.is_set():
                    if not select.select([master], [], [], 0.2)[0]:
                        continue
                    data += os.read(master, 256)
                    if b"\n" in data:
                        observed.append(data.strip())
                        if observed == [b"READ fixture-71"]:
                            os.write(master, b"ACK READ fixture-71\n")
                        return

            worker = threading.Thread(target=reply, daemon=True)
            worker.start()
            try:
                result = process.wait(timeout=150)
            except subprocess.TimeoutExpired:
                result = 124
            finally:
                if process.poll() is None:
                    process.kill()
                    process.wait()
                stop.set()
                worker.join()
            output.seek(0)
            log = output.read()
            sys.stdout.buffer.write(log)
            if result or observed != [b"READ fixture-71"] or b"port lifecycle and timed client exchange verified" not in log:
                sys.exit("Serial fixture failed")
    finally:
        os.close(master)
        os.close(slave)


if __name__ == "__main__":
    exchange(sys.argv[1:])
