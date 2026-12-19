"""Build one owner integration test on the JVM and as a native Linux executable."""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import xml.etree.ElementTree as ET
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
CASES = dict(line.split() for line in (HERE / "cases").read_text().splitlines())


def run(command, directory):
    subprocess.run(command, cwd=directory, check=True, timeout=900)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("product", choices=CASES)
    parser.add_argument("--suite", type=Path, required=True)
    parser.add_argument("--jdk", type=Path, required=True)
    parser.add_argument("--repository", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--toolchains", type=Path)
    parser.add_argument("--offline", action="store_true")
    args = parser.parse_args()
    suite = args.suite.resolve()
    project = suite / "ActivityMaster" / args.product
    jdk = args.jdk.resolve() / "bin"
    local = args.repository.resolve()
    args.output.mkdir(parents=True, exist_ok=True)
    work = Path(tempfile.mkdtemp(prefix=args.product + "-", dir=args.output.resolve()))
    print(f"Verification directory {work}", flush=True)
    selector = CASES[args.product]
    maven = ["mvn", "-B", "-ntp", f"-Dmaven.repo.local={local}", f"-Dtest={selector}"]
    # Maven 4 shares the suite's reactor output between invocations by default.
    # An isolated output keeps another product's clean build from removing dependencies.
    maven.append(f"-Dmaven.reactor.outputRepository={work / 'reactor'}")
    if args.toolchains:
        maven.extend(["-t", args.toolchains.resolve()])
    if args.offline:
        maven.append("-o")
    run([*maven, "clean", "package"], project)
    short, method = selector.split("#")
    report, = (project / "target/surefire-reports").glob(f"TEST-*.{short}.xml")
    result = ET.parse(report).getroot()
    if any(int(result.get(key)) != count for key, count in (("tests", 1), ("errors", 0), ("failures", 0), ("skipped", 0))):
        raise RuntimeError(f"Unexpected test counts in {report}")
    selection = result.get("name") + "#" + method
    module_path = [Path(name) for name in result.find("properties/property[@name='jdk.module.path']").get("value").split(os.pathsep)]
    # Surefire supplies the engine through its provider. The standalone launcher needs it explicitly.
    api, = (p for p in module_path if p.name.startswith("junit-jupiter-api-"))
    junit_version = api.name.removeprefix("junit-jupiter-api-").removesuffix(".jar")
    module_path.extend([
        local / f"org/junit/jupiter/junit-jupiter-engine/{junit_version}/junit-jupiter-engine-{junit_version}.jar",
        local / "com/guicedee/native-image/2.8.0-SNAPSHOT/native-image-2.8.0-SNAPSHOT.jar",
    ])
    module_path = list(dict.fromkeys(module_path))
    for entry in module_path:
        if not entry.exists():
            raise FileNotFoundError(entry)
    descriptor = (project / "src/test/java/module-info.java").read_text()
    module = re.search(r"^\s*(?:open\s+)?module\s+([\w.]+)\s*\{", descriptor, re.MULTILINE).group(1)
    (work / "module-info.java").write_text(
        f"module verification.scenario {{ requires org.junit.platform.launcher; requires {module}; }}\n"
    )
    path = os.pathsep.join(map(str, module_path))
    run([jdk / "javac", "-proc:none", "--module-path", path, "-d", "driver", "module-info.java", HERE / "Scenario.java"], work)
    launch = ["--add-reads", "org.jboss.logging=org.hibernate.reactive",
              "--add-reads", "org.hibernate.orm.core=com.guicedee.activitymaster.fsdm",
              "--add-modules", "ALL-MODULE-PATH", "--module-path", str(work / "driver") + os.pathsep + path,
              "-m", "verification.scenario/verification.Scenario"]
    trace = work / "metadata"
    run([jdk / "java", "-DOTEL_SDK_DISABLED=true", "-Xmx1900m", f"-agentlib:native-image-agent=config-output-dir={trace}",
         *launch, selection], work)
    metadata = trace / "reachability-metadata.json"
    data = json.loads(metadata.read_text())
    # The entity modules have no module annotations. Packing module-info.class as a classpath
    # resource makes the JDK try to define a synthetic class for the descriptor at runtime.
    resources = [entry for entry in data["resources"] if entry.get("glob") != "module-info.class"]
    # Surefire can load the database fixture from a dependency's classified test JAR.
    # A classpath glob does not register resources owned by a named JPMS module.
    fixture_files = ("META-INF/persistence.xml", "ehcache.xml")
    fixture_resources = [(module, name) for name in fixture_files
                         if (project / "target/test-classes" / name).is_file()]
    for artifact in module_path:
        if artifact.name.endswith("-tests.jar"):
            with ZipFile(artifact) as jar:
                names = set(fixture_files).intersection(jar.namelist())
            if names:
                description = subprocess.check_output([jdk / "jar", "--describe-module", "--file", artifact], text=True)
                owner = description.split()[0].split("@", 1)[0]
                fixture_resources.extend((owner, name) for name in sorted(names))
    for owner, name in fixture_resources:
        entry = {"module": owner, "glob": name}
        if entry not in resources:
            resources.append(entry)
    data["resources"] = resources
    metadata.write_text(json.dumps(data, indent=2) + "\n")
    helper = suite / "GuicedEE/examples/tools/native-image/build.py"
    spec = importlib.util.spec_from_file_location("guiced_example_build", helper)
    examples = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(examples)
    options = examples.dependency_options(module_path)
    if any(p.name.startswith("angus-mail-") for p in module_path):
        options.extend(["--add-reads=org.eclipse.angus.mail=org.graalvm.nativeimage",
                        "--add-opens=org.eclipse.angus.mail/org.eclipse.angus.mail.nativeimage=org.graalvm.nativeimage.builder"])
    binary = work / "scenario"
    run([jdk / "native-image", "--no-fallback", "-Ob", *options,
         "-J-Xmx7g", "--parallelism=5", "--features=com.guicedee.nativeimage.GuiceNativeFeature",
         "--initialize-at-run-time=io.netty", "-H:+UnlockExperimentalVMOptions",
         "-H:ServiceLoaderFeatureExcludeServices=org.hibernate.bytecode.spi.BytecodeProvider",
         "-H:+SharedArenaSupport", f"-H:ConfigurationFileDirectories={trace}", "-H:-UnlockExperimentalVMOptions",
         "-o", binary, *launch], work)
    network = ["-Djava.net.preferIPv4Stack=true"] if os.environ.get("TESTCONTAINERS_HOST_OVERRIDE") == "127.0.0.1" else []
    run([binary, *network, "-DGUICEDEE_DISCOVERY_MODE=spi", selection], work)
    with binary.open("rb") as stream:
        digest = hashlib.file_digest(stream, "sha256").hexdigest()
    receipt = {"product": args.product, "method": selection, "jvm": "passed", "native": "passed", "sha256": digest}
    (work / "result.json").write_text(json.dumps(receipt, indent=2) + "\n")
    print(json.dumps(receipt))


if __name__ == "__main__":
    main()
