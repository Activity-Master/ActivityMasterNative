"""Send one message through the given ActivityMaster launcher and inspect its Mailpit delivery."""
import json
import subprocess
import sys
import time
from urllib.request import urlopen

IMAGE = "axllent/mailpit@sha256:aef2aacc11f075ec0fb6874275ee4a421e688e11a96ebb296134d1735c7761ce"


def docker(*args):
    return subprocess.check_output(["docker", *args], text=True).strip()


def verify(command):
    container = docker("run", "-d", "-p", "127.0.0.1::1025", "-p", "127.0.0.1::8025", IMAGE)
    try:
        api = "http://" + docker("port", container, "8025/tcp")
        smtp = docker("port", container, "1025/tcp").rsplit(":", 1)[1]

        def get(path):
            with urlopen(api + path, timeout=3) as response:
                return json.load(response)

        for attempt in range(50):
            try:
                if get("/api/v1/messages")["total"] != 0:
                    raise ValueError("Mailpit fixture already contains messages")
                break
            except OSError:
                if attempt == 49:
                    raise
                time.sleep(0.2)

        subprocess.run([*command, "--smtp", smtp], check=True, timeout=45)
        messages = get("/api/v1/messages")
        if messages["total"] != 1:
            raise ValueError("Expected one delivered message")
        message = get("/api/v1/message/" + messages["messages"][0]["ID"])
        if (message["From"]["Address"] != "sender@example.test" or
                [recipient["Address"] for recipient in message["To"]] != ["recipient@example.test"] or
                message["Subject"] != "Activity Master native SMTP" or
                message["Text"].strip() != "Delivered by MailTransportService"):
            raise ValueError("Delivered envelope or content differs from the fixture")
    finally:
        docker("rm", "-fv", container)
    print("MailMaster envelope and content verified")


if __name__ == "__main__":
    if len(sys.argv) < 2:
        sys.exit("Usage: smtp.py EXECUTABLE [ARGUMENT ...]")
    verify(sys.argv[1:])
