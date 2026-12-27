"""Build and exercise the Activity Master serial consumer on two fresh fixtures."""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import secrets
import subprocess
import sys
import tempfile
import time

HERE = Path(__file__).resolve().parent
POSTGRES = "postgres@sha256:97fb53376be3e4fb1a8a61421daa69dcc3bf2fa39bda3259f5245f9a455af1a9"


def launch(command, work):
    env = dict(os.environ, POSTGRES_DB="fsdm", POSTGRES_PASSWORD=secrets.token_hex(24))
    def docker(*args):
        return subprocess.check_output(["docker", *args], text=True, env=env).strip()

    container = docker("run", "-d", "--env", "POSTGRES_DB", "--env", "POSTGRES_PASSWORD",
                       "-p", "127.0.0.1::5432", POSTGRES)
    try:
        port = docker("port", container, "5432/tcp").rsplit(":", 1)[1]
        for attempt in range(60):
            if subprocess.run(["docker", "exec", container, "pg_isready", "-h", "127.0.0.1"],
                              capture_output=True).returncode == 0:
                break
            time.sleep(0.5)
        else:
            raise RuntimeError("PostgreSQL fixture failed to start")
        env.update(FSDM_DBSERVER="127.0.0.1", FSDM_DBPORT=port, FSDM_SSL_MODE="disable",
                   FSDM_USER="postgres", FSDM_PASSWORD=env["POSTGRES_PASSWORD"], FSDM_DBNAME="fsdm",
                   ENVIRONMENT="test", GUICEDEE_DISCOVERY_MODE="spi", OTEL_SDK_DISABLED="true", HTTP_PORT="0")
        subprocess.run([sys.executable, HERE / "peer.py", *command], env=env, cwd=work, check=True)
        schema = docker("exec", container, "psql", "-At", "-U", "postgres", "-d", "fsdm", "-c",
                        "select to_regclass('resource.resourceitem')")
        if schema != "resource.resourceitem":
            raise RuntimeError("Activity Master did not install its database schema")
    finally:
        docker("rm", "-fv", container)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("suite", "repository", "jdk", "output"):
        parser.add_argument("--" + name, type=Path, required=True)
    parser.add_argument("--offline", action="store_true")
    parser.add_argument("--toolchains", type=Path)
    args = parser.parse_args()
    suite = args.suite.resolve()
    jdk = args.jdk.resolve() / "bin"
    repo = args.repository.resolve()
    args.output.mkdir(parents=True, exist_ok=True)
    work = Path(tempfile.mkdtemp(prefix="serial-", dir=args.output.resolve()))
    print(f"Verification directory {work}", flush=True)
    project = suite / "ActivityMaster/cerial"
    cpfile = work / "dependencies.txt"
    maven = ["mvn", "-B", "-ntp", "-DskipTests", f"-Dmaven.repo.local={repo}"]
    if args.toolchains:
        maven.extend(["-t", args.toolchains.resolve()])
    if args.offline:
        maven.append("-o")
    subprocess.run([*maven, "package", "dependency:build-classpath", "-DincludeScope=runtime",
                    f"-Dmdep.outputFile={cpfile}"], cwd=project, check=True)
    dependencies = [project / "target/classes", *map(Path, cpfile.read_text().strip().split(os.pathsep))]
    cp = os.pathsep.join(map(str, dependencies))
    subprocess.run([jdk / "javac", "-proc:none", "--module-path", cp, "-d", work / "classes",
                    HERE / "module-info.java", HERE / "SerialExchange.java"], check=True)
    cp = str(work / "classes") + os.pathsep + cp
    module = "verification.serial/verification.SerialExchange"
    trace = work / "metadata"
    launch([jdk / "java", f"-agentlib:native-image-agent=config-output-dir={trace}",
            "--module-path", cp, "-m", module], work)
    metadata = trace / "reachability-metadata.json"
    data = json.loads(metadata.read_text())
    data["resources"] = [entry for entry in data["resources"] if entry.get("glob") != "module-info.class"]
    metadata.write_text(json.dumps(data, indent=2) + "\n")
    spec = importlib.util.spec_from_file_location("example_build", suite / "GuicedEE/examples/tools/native-image/build.py")
    examples = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(examples)
    hosted = repo / "com/guicedee/native-image/2.9.0-SNAPSHOT/native-image-2.9.0-SNAPSHOT.jar"
    # Consumers can optionally declare the hosted feature themselves.
    if hosted not in dependencies:
        cp += os.pathsep + str(hosted)
    binary = work / "serial"
    subprocess.run([jdk / "native-image", "--no-fallback", "-Ob", "-J-Xmx6g", "--parallelism=5",
                    *examples.dependency_options(dependencies), "--add-modules", "ALL-MODULE-PATH",
                    "--features=com.guicedee.nativeimage.GuiceNativeFeature", "--initialize-at-run-time=io.netty",
                    "-H:+UnlockExperimentalVMOptions", "-H:ServiceLoaderFeatureExcludeServices=org.hibernate.bytecode.spi.BytecodeProvider",
                    "-H:+SharedArenaSupport", f"-H:ConfigurationFileDirectories={trace}", "-H:-UnlockExperimentalVMOptions",
                    "--module-path", cp, "-m", module, "-o", binary], cwd=work, check=True)
    launch([binary], work)
    with binary.open("rb") as stream:
        digest = hashlib.file_digest(stream, "sha256").hexdigest()
    receipt = dict(jvm="passed", native="passed", sha256=digest, postgres=POSTGRES,
                   assertion="PTY acknowledged one timed message and closed", cleanup="both database fixtures removed")
    (work / "result.json").write_text(json.dumps(receipt, indent=2) + "\n")
    print(json.dumps(receipt))


if __name__ == "__main__":
    main()
