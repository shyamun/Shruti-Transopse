"""Sets up a class server from nothing and checks that it works.

    python3 ci/check_server.py machine   in a virtual machine, exactly as the "Deploy to Oracle Cloud" button does it
    python3 ci/check_server.py here      on this computer (it has to be a throwaway one, with Ubuntu)

The virtual machine has the size of Oracle's smallest free server and Oracle's firewall. It's also restarted, because
Oracle does that now and then. It needs KVM, Docker, and the packages qemu-system-x86 and cloud-image-utils.
"""
import base64
import os
import pathlib
import re
import shutil
import socket
import struct
import subprocess
import sys
import tempfile
import time

ROOT = pathlib.Path(__file__).resolve().parent.parent
RESULTS = ROOT / "check-results"
WORK = pathlib.Path(tempfile.mkdtemp())
CLIENT_ID, OWNER = "123-abc.apps.googleusercontent.com", "teacher@gmail.com"
IMAGE = "https://cloud-images.ubuntu.com/noble/current/noble-server-cloudimg-amd64.img"
SHIFT = 10000  # The virtual machine's port 443 is port 10443 here, because GitHub's computers use some ports themselves.
failures = 0


def run(*command, **more):
    return subprocess.run(command, check=True, text=True, stdout=subprocess.PIPE, **more).stdout


def check(what, right, detail=""):
    global failures
    failures += not right
    print(f"{'ok  ' if right else 'FAIL'} {what}{f'  ({detail})' if detail and not right else ''}", flush=True)


def calls_get_in(port):
    """LiveKit waits for a caller to speak first, and hangs up on nonsense. A port that is closed hangs up at once,
    and one that the firewall blocks never does."""
    try:
        with socket.create_connection(("127.0.0.1", port), timeout=5) as connection:
            connection.settimeout(2)
            try:
                connection.recv(1)
                return False
            except TimeoutError:
                connection.sendall(b"\0\x04what")
            connection.settimeout(10)
            return connection.recv(1) == b""
    except OSError:
        return False


def web_page_on(port):
    try:
        with socket.create_connection(("127.0.0.1", port), timeout=5) as connection:
            connection.sendall(b"GET / HTTP/1.0\r\n\r\n")
            return connection.recv(1) != b""
    except OSError:
        return False


def relay_answers(shift):
    """Asks the relay on UDP port 443 "what is my address?", which is how every call starts."""
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sock:
        sock.settimeout(2)
        for _ in range(3):
            sock.sendto(struct.pack("!HHI", 1, 0, 0x2112A442) + os.urandom(12), ("127.0.0.1", 443 + shift))
            try:
                return sock.recv(200)[:2] == b"\x01\x01"
            except OSError:
                pass
    return False


def look_at(host, authority, when, shift=0):
    """Uses the server the way phones do. Its ports are this computer's ports plus [shift]."""
    def web(url):
        port = shift + (443 if url.startswith("https") else 80)
        command = ["curl", "-sS", "-m", "10", "--cacert", authority, "--connect-to", f"::127.0.0.1:{port}", "-w", " %{http_code} %{redirect_url}", url]
        return subprocess.run(command, text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT).stdout

    about = web(f"https://{host}/about")
    check(f"{when}: the app can ask how to sign in", CLIENT_ID in about and " 200 " in about, about)
    check(f"{when}: the page shows the address", f"<code>{host}</code>" in web(f"https://{host}/"))
    check(f"{when}: port 80 leads to the safe page", f"https://{host}/" in web(f"http://{host}/"))
    joining = web(f"https://{host}/rtc/validate")
    check(f"{when}: nobody joins a class without a pass", " 401 " in joining, joining)
    check(f"{when}: calls get through on TCP port 7881", calls_get_in(7881 + shift))
    check(f"{when}: the relay answers on UDP port 443", relay_answers(shift))


def what_oracle_gives_the_server():
    """The text that starts everything on a new server, made by oracle.tf itself."""
    stack = WORK / "stack"
    shutil.copytree(ROOT / "server", stack)
    shutil.copy(ROOT / "ci/server/certificates.caddy", stack)
    terraform = ["docker", "run", "--rm", "-i", "-v", f"{stack}:/stack", "-w", "/stack", "hashicorp/terraform:1.5.7"]
    run(*terraform, "init", "-input=false")
    print(run(*terraform, "validate", "-no-color").strip())
    run(*terraform, "fmt", "-check", "-diff")
    values = {"google_client_id": CLIENT_ID, "owner": OWNER, "region": "r", "tenancy_ocid": "t", "compartment_ocid": "c"}
    text = run(*terraform, "console", *[f"-var={k}={v}" for k, v in values.items()], input="base64encode(local.first_start)\n")
    encoded = text.strip().strip('"')
    check("it fits in what Oracle accepts", len(encoded) < 32000, f"{len(encoded)} bytes")
    return base64.b64decode(encoded)


def in_a_virtual_machine():
    (WORK / "user-data").write_bytes(what_oracle_gives_the_server())
    # Ubuntu's image differs from Oracle's in its firewall. The rest is only for this check.
    parts = [ROOT / "ci/server/oracle_firewall.sh", ROOT / "ci/server/trust.sh"]
    (WORK / "vendor-data").write_text(
        "#!/bin/bash\n(\n" + parts[0].read_text() + ")\nsystemd-run --unit=trust bash -c '" + parts[1].read_text().replace("'", "'\\''") + "'\n")
    run("ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-f", str(WORK / "key"))
    (WORK / "meta-data").write_text(f"instance-id: class-server\npublic-keys:\n  - {(WORK / 'key.pub').read_text()}")
    run("curl", "-fsSL", "-o", str(WORK / "ubuntu.img"), IMAGE)
    run("qemu-img", "create", "-q", "-f", "qcow2", "-F", "qcow2", "-b", str(WORK / "ubuntu.img"), str(WORK / "disk.qcow2"), "47G")
    run("cloud-localds", "--vendor-data", str(WORK / "vendor-data"), str(WORK / "seed.img"), str(WORK / "user-data"), str(WORK / "meta-data"))
    ports = [f"hostfwd=tcp:127.0.0.1:{p + SHIFT}-:{p}" for p in (22, 80, 443, 7880, 7881, 7890)] + [f"hostfwd=udp:127.0.0.1:{443 + SHIFT}-:443"]
    run(
        "qemu-system-x86_64", "-enable-kvm", "-cpu", "host", "-smp", "2", "-m", "1024", "-display", "none", "-daemonize",
        "-drive", f"file={WORK / 'disk.qcow2'},if=virtio", "-drive", f"file={WORK / 'seed.img'},if=virtio,format=raw",
        "-nic", ",".join(["user,model=virtio-net-pci", *ports]), "-serial", f"file:{RESULTS / 'machine.txt'}",
    )
    began = time.time()

    def inside(command, wait=60):
        """Runs a command on the server. It may still be starting."""
        until = time.time() + wait
        while True:
            answer = subprocess.run(
                ["ssh", "-i", str(WORK / "key"), "-p", str(22 + SHIFT), "-o", "StrictHostKeyChecking=no", "-o", "UserKnownHostsFile=/dev/null",
                 "-o", "LogLevel=ERROR", "-o", "ConnectTimeout=5", "ubuntu@127.0.0.1", command],
                text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
            if answer.returncode != 255 or time.time() > until:
                return answer.stdout.strip()
            time.sleep(3)

    status = inside("sudo cloud-init status --wait --long", wait=180)
    (RESULTS / "first_start.txt").write_text(inside("sudo cat /var/log/cloud-init-output.log"))
    print(f"The first start took {time.time() - began:.0f} seconds")
    check("the server sets itself up", "status: done" in status, status)
    settings = dict(line.split("=", 1) for line in inside("sudo cat /opt/shruti-call/.env").splitlines())
    host = settings["HOST"]
    check("its name comes from its public address", host == settings["PUBLIC_IP"].replace(".", "-") + ".sslip.io", str(settings))
    check("only the administrator can read its secrets", inside("stat -c '%a %U' /opt/shruti-call/.env") == "600 root")
    (WORK / "root.crt").write_text(inside("sudo cat /usr/local/share/ca-certificates/class-server.crt"))
    look_at(host, str(WORK / "root.crt"), "new", SHIFT)
    check("what only the server may use is closed", not web_page_on(7880 + SHIFT) and not web_page_on(7890 + SHIFT))
    check("the server itself can use it", "OK" in inside("curl -s http://127.0.0.1:7880/"))

    again = inside("sudo /opt/shruti-call/setup.sh 2>&1")
    check("setting it up again changes nothing", f"use this address as your class server: {host}" in again, again[-600:])
    check("its secrets stay the same", settings == dict(line.split("=", 1) for line in inside("sudo cat /opt/shruti-call/.env").splitlines()))
    rules = inside("sudo cat /etc/iptables/rules.v4")
    check("the firewall is opened once", rules.count("443,7882") == 1 and rules.count("80,443,7881") == 1, rules)
    before = inside("cat /proc/sys/kernel/random/boot_id")
    inside("sudo systemctl reboot")
    until = time.time() + 180
    while inside("cat /proc/sys/kernel/random/boot_id") in (before, "") and time.time() < until:
        time.sleep(2)
    while CLIENT_ID not in inside(f"curl -s --resolve {host}:443:127.0.0.1 https://{host}/about") and time.time() < until:
        time.sleep(2)
    look_at(host, str(WORK / "root.crt"), "restarted", SHIFT)
    time.sleep(20)
    print(inside("free -m; df -h / | tail -1; uptime; sudo docker stats --no-stream --format '{{.Name}} {{.MemUsage}}'; docker --version"))
    memory = inside("free -m").splitlines()[1].split()
    print(f"Memory in use: {int(memory[1]) - int(memory[6])} MB")


def on_this_computer():
    if not os.environ.get("GITHUB_ACTIONS"):
        sys.exit("This removes Docker and everything in it, so it only runs on GitHub's computers.")
    # They come with a Docker of their own. A new server doesn't have one.
    mine = [name for name in run("dpkg-query", "-W", "-f=${Package}\n").splitlines() if re.match(r"docker|containerd|moby", name)]
    run("sudo", "systemctl", "stop", "docker.service", "docker.socket")
    run("sudo", "apt-get", "purge", "-y", "-q", *mine)
    run("sudo", "rm", "-rf", "/var/lib/docker", "/var/lib/containerd")
    check("there is no Docker yet", not shutil.which("docker"))
    folder = WORK / "server"
    shutil.copytree(ROOT / "server", folder)
    shutil.copy(ROOT / "ci/server/certificates.caddy", folder)
    trust = subprocess.Popen(["sudo", str(ROOT / "ci/server/trust.sh")], stdout=subprocess.DEVNULL)
    began = time.time()
    said = subprocess.run(["sudo", str(folder / "setup.sh"), CLIENT_ID, OWNER], text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    (RESULTS / "first_start.txt").write_text(said.stdout)
    print(f"Setting it up took {time.time() - began:.0f} seconds on {os.uname().machine}")
    trust.wait(30)
    ready = re.search(r"as your class server: (\S+)", said.stdout)
    check("the server sets itself up", said.returncode == 0 and ready, said.stdout[-1500:])
    if ready:
        look_at(ready[1], "/etc/ssl/certs/ca-certificates.crt", "new")


RESULTS.mkdir(exist_ok=True)
{"machine": in_a_virtual_machine, "here": on_this_computer}[sys.argv[1]]()
print(f"{failures} failed")
sys.exit(bool(failures))
