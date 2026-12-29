#!/usr/bin/env python3
"""Replay security gate: current Git tree, optional history, and resolved components.

Only public package coordinates and versions are sent to OSV. No source, secrets,
or project identifiers are sent. The gate is not a reachability analysis, OS/SDK
scanner, or proof of absence of vulnerabilities.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import subprocess
import sys
import tempfile
import urllib.error
import urllib.request
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OSV = "https://api.osv.dev/v1"
# Reviewed against https://gradle.org/release-checksums/ before updating.
WRAPPERS = {
    "8.14.9": (
        "a74b0d619ee5e00f660528209c00d653b176ff2bdd98f449573c5817c74cb8ff",
        "ad16bca46cb71bb5887c546860d93992aeee35c1fdaf4a242b0a612375d937e0",
    )
}
# These test-only artifacts are resolved by Robolectric itself, not Gradle.
# DefaultSdkProvider at the corresponding upstream release identifies these
# preinstrumented SDK 34 and 35 versions (tests use SDK 34; resources SDK 35).
ROBO_SDKS = {
    "4.18.1": ("14-robolectric-10818077-i7", "15-robolectric-14663667-2-i7"),
}
SECRET_RULES = [
    ("OpenAI key", rb"(?<![A-Za-z0-9_-])sk-(?:(?:proj|svcacct)-[A-Za-z0-9_-]{30,}|[A-Za-z0-9]{48})(?![A-Za-z0-9_-])"),
    ("Anthropic key", rb"sk-ant-api03-[A-Za-z0-9_-]{30,}"),
    ("Google API key", rb"(?<![A-Za-z0-9_-])AIza[0-9A-Za-z_-]{35}(?![A-Za-z0-9_-])"),
    ("Groq key", rb"(?<![A-Za-z0-9_-])gsk_[0-9A-Za-z_-]{40,}"),
    ("OpenRouter key", rb"(?<![A-Za-z0-9_-])sk-or-v1-[0-9A-Za-z_-]{30,}"),
    ("AWS access ID", rb"(?<![A-Z0-9])(?:AKIA|ASIA)[A-Z0-9]{16}(?![A-Z0-9])"),
    ("GitHub token", rb"(?<![A-Za-z0-9_])gh[pousr]_[A-Za-z0-9]{36}(?![A-Za-z0-9_])|github_pat_[A-Za-z0-9_]{80,}"),
    ("Slack token", rb"xox[baprs]-[A-Za-z0-9-]{20,}"),
    ("Private key PEM", rb"-----BEGIN (?:RSA |EC |OPENSSH |DSA |ENCRYPTED )?PRIVATE KEY-----"),
]
SECRET_RULES = [(name, re.compile(pattern)) for name, pattern in SECRET_RULES]
KEY_FILE = re.compile(r"(?:\.jks|\.keystore|\.p12|\.pfx|\.mobileprovision|\.key)$|(?:^|/)(?:id_rsa|id_ed25519|\.env(?:\.[^/]+)?)$", re.I)
COORDINATE = re.compile(r"^[A-Za-z0-9_@./:+-]{1,250}$")
ADVISORY_ID = re.compile(r"^[A-Za-z0-9_.-]{1,100}$")
ACTION = re.compile(r"^(actions/[A-Za-z0-9_-]+)@([a-f0-9]{40})$")
# Resolve actual variants, not regexes over declared Maven version strings.
INIT = """
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.UnresolvedDependencyResult
import groovy.json.JsonOutput
gradle.projectsEvaluated {
    def root = gradle.rootProject
    root.tasks.register('replaySecurityInventory') {
        doLast {
            def records = []
            def resolved = []
            def inventory = { scope, projectPath, cfg ->
                if (cfg == null || !cfg.canBeResolved) {
                    throw new GradleException('Required security inventory configuration is not resolvable')
                }
                def result = cfg.incoming.resolutionResult
                if (result.allDependencies.any { it instanceof UnresolvedDependencyResult }) {
                    throw new GradleException('Security inventory has unresolved dependencies')
                }
                // Also resolve actual artifact files so repository/dependency verification
                // failures cannot be hidden behind metadata-only success.
                // Restrict artifact validation to external modules. The app's own
                // class/resource outputs need compilation and are not dependencies.
                cfg.incoming.artifactView { view ->
                    view.componentFilter { id -> id instanceof ModuleComponentIdentifier }
                }.files.files
                result.allComponents.each { component ->
                    def id = component.id
                    if (id instanceof ModuleComponentIdentifier) {
                        records << [scope, id.group + ':' + id.module, id.version]
                    }
                }
                resolved << [scope, projectPath, cfg.name]
            }
            def app = root.findProject(':app')
            if (app == null || root.allprojects.size() != 2) {
                throw new GradleException('Review security inventory for changed project structure')
            }
            inventory('runtime', app.path, app.configurations.findByName('debugRuntimeClasspath'))
            inventory('runtime', app.path, app.configurations.findByName('releaseRuntimeClasspath'))
            inventory('test', app.path, app.configurations.findByName('debugUnitTestRuntimeClasspath'))
            inventory('build', app.path, app.configurations.findByName('replayLintSecurity'))
            root.allprojects.each { p ->
                inventory('build', p.path, p.buildscript.configurations.findByName('classpath'))
            }
            println 'REPLAY_SECURITY_INVENTORY=' + JsonOutput.toJson(
                [gradleVersion: gradle.gradleVersion, resolved: resolved, records: records])
        }
    }
}
"""


class AuditError(RuntimeError):
    """Publicly safe failure message only."""


def git(*args: str) -> bytes:
    try:
        return subprocess.check_output(["git", *args], cwd=ROOT, stderr=subprocess.DEVNULL)
    except subprocess.CalledProcessError:
        raise AuditError("Git inventory unavailable") from None


def sha(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def verify_wrapper() -> str:
    props = dict(
        line.split("=", 1)
        for line in (ROOT / "gradle/wrapper/gradle-wrapper.properties").read_text().splitlines()
        if "=" in line and not line.startswith("#")
    )
    url = props.get("distributionUrl", "").replace(r"\:", ":")
    match = re.fullmatch(r"https://(?:services|downloads)\.gradle\.org/distributions/gradle-([0-9.]+)-bin\.zip", url)
    if not match or match[1] not in WRAPPERS:
        raise AuditError("Gradle distribution not in reviewed checksum inventory")
    version = match[1]
    expected_zip, expected_wrapper = WRAPPERS[version]
    if props.get("distributionSha256Sum", "").lower() != expected_zip:
        raise AuditError("Missing or unexpected Gradle distribution SHA-256 pin")
    if sha(ROOT / "gradle/wrapper/gradle-wrapper.jar") != expected_wrapper:
        raise AuditError("Unexpected Gradle wrapper JAR SHA-256")
    print("Verified Gradle wrapper and distribution pin:", version)
    return version


def scan_git(history: bool) -> int:
    current = {}
    for entry in git("ls-tree", "-r", "-z", "HEAD").split(b"\0"):
        if not entry:
            continue
        meta, raw_path = entry.split(b"\t", 1)
        mode, kind, oid = meta.decode("ascii").split()
        path = raw_path.decode("utf-8", "replace")
        if kind == "blob":
            current.setdefault(oid, []).append(path)
    errors = 0

    def safe_path(path: str) -> str:
        value = path.encode("utf-8")
        for _, pattern in SECRET_RULES:
            value = pattern.sub(b"[REDACTED]", value)
        return repr(value.decode("utf-8", "replace"))

    for oid, paths in sorted(current.items()):
        for path in paths:
            if KEY_FILE.search(path):
                print("SECRET FILE candidate:", safe_path(path), "blob", oid)
                errors += 1
            if (path.lower().endswith((".jar", ".aar", ".so", ".dylib", ".framework", ".xcframework"))
                    and path != "gradle/wrapper/gradle-wrapper.jar"):
                print("UNINVENTORIED BINARY:", safe_path(path))
                errors += 1
            if re.search(r"(?:^|/)(?:Package\.swift|Package\.resolved|Podfile(?:\.lock)?|Cartfile(?:\.resolved)?)$", path):
                print("UNINVENTORIED APPLE PACKAGE MANIFEST:", safe_path(path))
                errors += 1
    objects = set(current)
    if history:
        if git("rev-parse", "--is-shallow-repository").strip() == b"true":
            raise AuditError("Full history scan requested on a shallow checkout")
        objects.update(git("rev-list", "--objects", "--no-object-names", "HEAD").decode("ascii").split())
        for raw_path in git("log", "--format=", "--name-only", "-z", "HEAD").split(b"\0"):
            path = raw_path.decode("utf-8", "replace").strip()
            if KEY_FILE.search(path) and not any(path in p for p in current.values()):
                print("SECRET FILE candidate in history:", safe_path(path))
                errors += 1
    inspected = 0
    for oid in sorted(objects):
        if git("cat-file", "-t", oid).strip() != b"blob":
            continue
        if int(git("cat-file", "-s", oid)) > 32 * 1024 * 1024:
            raise AuditError("Oversized committed blob requires manual secret review")
        data = git("cat-file", "blob", oid)
        inspected += 1
        for name, pattern in SECRET_RULES:
            if pattern.search(data):
                where = safe_path(current[oid][0]) if oid in current else "historical blob"
                print("SECRET candidate:", name, where, oid)
                errors += 1
    # Also inspect local changes before a signed local build or commit. Ignored
    # paths (including private build material) are not crawled.
    changed = set(git("ls-files", "-m", "-o", "--exclude-standard", "-z").split(b"\0"))
    for raw_path in sorted(changed):
        if not raw_path:
            continue
        path = raw_path.decode("utf-8", "replace")
        file = ROOT / path
        if file.is_symlink() or KEY_FILE.search(path):
            print("SECRET FILE or unreviewed symlink candidate:", safe_path(path))
            errors += 1
            continue
        if not file.is_file():
            continue
        if file.stat().st_size>32*1024*1024:
            raise AuditError("Oversized local project file requires manual review")
        data=file.read_bytes()
        inspected += 1
        for name, pattern in SECRET_RULES:
            if pattern.search(data):
                print("SECRET candidate:", name, safe_path(path))
                errors += 1
    project = (ROOT / "ios/Replay.xcodeproj/project.pbxproj").read_text()
    if any(key in project for key in ("XCRemoteSwiftPackageReference", "XCLocalSwiftPackageReference",
                                         "XCSwiftPackageProductDependency", ".xcframework")):
        print("UNINVENTORIED APPLE PACKAGE REFERENCE")
        errors += 1
    print("Secret scan:", inspected, "Git blobs;", errors, "candidate(s); no values printed")
    return errors


def component(scope: str, ecosystem: str, name: str, version: str) -> tuple[str, str, str, str]:
    if not isinstance(name, str) or not isinstance(version, str) or not COORDINATE.fullmatch(name) or not COORDINATE.fullmatch(version):
        raise AuditError("Invalid component coordinate in inventory")
    return scope, ecosystem, name, version


def resolve_gradle(command: str, expected: str) -> set[tuple[str, str, str, str]]:
    with tempfile.TemporaryDirectory(prefix="replay-security-") as path:
        init = Path(path) / "inventory.gradle"
        init.write_text(INIT)
        args = [command, "--no-daemon", "--console=plain", "-I", str(init), "replaySecurityInventory"]
        try:
            # Never log Gradle output here: local init scripts may contain credentials.
            out = subprocess.run(args, cwd=ROOT, capture_output=True, timeout=600, check=True).stdout
        except subprocess.CalledProcessError as exc:
            # Never print raw output (including on hosted CI). It may contain
            # credentials, paths, or arbitrary plugin messages. Report only
            # known diagnostic categories and public dependency coordinates.
            output = (exc.stdout or b"") + b"\n" + (exc.stderr or b"")
            categories = {
                b"verification failed": "dependency verification failed",
                b"Dependency verification": "dependency verification",
                b"Checksum verification failed": "distribution checksum verification failed",
                b"SocketTimeoutException": "network timeout",
                b"Read timed out": "network timeout",
                b"UnknownHostException": "DNS resolution failed",
                b"SSLHandshakeException": "TLS handshake failed",
                b"Could not resolve": "dependency resolution failed",
                b"Could not find": "dependency or tool missing",
                b"SDK location not found": "Android SDK location missing",
                b"Failed to find target": "Android SDK target missing",
                b"No matching variant": "dependency variant mismatch",
                b"Unsupported class file major version": "Java version mismatch",
                b"Permission denied": "launcher permission denied",
                b"Gradle distribution": "Gradle distribution setup",
                b"daemon disappeared": "Gradle daemon exited",
                b"Could not compile": "build script compilation failed",
                b"Security inventory has unresolved dependencies": "inventory has unresolved dependencies",
            }
            matched = sorted({label for marker, label in categories.items() if marker.lower() in output.lower()})
            if matched:
                print("Gradle failure categories:", ", ".join(matched), file=sys.stderr)
            # Known public Maven groups only. No raw lines or arbitrary values.
            known_groups = rb"(?:com\.android(?:\.[A-Za-z0-9_-]+)*|com\.google(?:\.[A-Za-z0-9_-]+)*|org\.(?:robolectric|bouncycastle|jetbrains|apache|ow2|gradle)(?:\.[A-Za-z0-9_-]+)*|io\.netty|junit)"
            coordinates = re.findall(rb"(?:" + known_groups + rb"):[A-Za-z0-9_.-]{1,90}:[0-9][0-9A-Za-z_.+-]{0,40}(?![A-Za-z0-9_.+-])", output)
            if coordinates:
                print("Referenced public Maven coordinates:", ", ".join(sorted({x.decode("ascii") for x in coordinates})[:30]), file=sys.stderr)
            raise AuditError("Gradle dependency resolution failed; exit " + str(exc.returncode)) from None
        except subprocess.TimeoutExpired:
            raise AuditError("Gradle inventory timed out; audit incomplete") from None
        except OSError:
            raise AuditError("Could not start verified Gradle launcher; audit incomplete") from None
    prefix = b"REPLAY_SECURITY_INVENTORY="
    messages = [row[len(prefix):] for row in out.splitlines() if row.startswith(prefix)]
    if len(messages) != 1:
        raise AuditError("Missing exact Gradle security inventory")
    result = json.loads(messages[0])
    if result.get("gradleVersion") != expected:
        raise AuditError("Resolved Gradle version differs from verified wrapper pin")
    resolved = set(tuple(row) for row in result["resolved"])
    required = {("runtime", ":app", "debugRuntimeClasspath"),
                ("runtime", ":app", "releaseRuntimeClasspath"),
                ("test", ":app", "debugUnitTestRuntimeClasspath"),
                ("build", ":app", "replayLintSecurity"),
                ("build", ":", "classpath"), ("build", ":app", "classpath")}
    if not required.issubset(resolved):
        raise AuditError("Incomplete Gradle configuration inventory")
    comps = {component(scope, "Maven", name, version) for scope, name, version in result["records"]}
    if not any(scope == "build" and name == "com.android.tools.build:gradle" for scope, _, name, _ in comps):
        raise AuditError("Android Gradle plugin missing from resolved build classpath")
    comps.add(component("build", "Maven", "org.gradle:gradle-core", expected))
    for _, _, _, version in [x for x in comps if x[:3] == ("test", "Maven", "org.robolectric:robolectric")]:
        if version not in ROBO_SDKS:
            raise AuditError("Review Robolectric's separately resolved Android SDK inventory")
        for sdk in ROBO_SDKS[version]:
            comps.add(component("test", "Maven", "org.robolectric:android-all-instrumented", sdk))
    if not any(x[:3] == ("test", "Maven", "org.robolectric:robolectric") for x in comps):
        raise AuditError("Robolectric missing from resolved unit-test runtime")
    return comps


def standalone_json() -> tuple[str, str, str, str]:
    source = (ROOT / "tests/run.sh").read_text()
    versions = set(re.findall(r"/org/json/json/([0-9]{8})/json-\1\.jar", source))
    if len(versions) != 1:
        raise AuditError("Review standalone JVM JSON test dependency inventory")
    return component("test", "Maven", "org.json:json", versions.pop())


def request_json(url: str, payload=None):
    data = None if payload is None else json.dumps(payload).encode("utf-8")
    headers = {"Accept": "application/json", "User-Agent": "Replay-dependency-audit"}
    if data is not None:
        headers["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=data, headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=30) as reply:
            if not (200 <= reply.status < 300):
                raise AuditError("Dependency advisory or manifest service returned non-success")
            raw = reply.read(20 * 1024 * 1024 + 1)
            if len(raw) > 20 * 1024 * 1024:
                raise AuditError("Advisory or manifest exceeded size limit")
            return json.loads(raw)
    except (OSError, ValueError):
        raise AuditError("Dependency advisory or manifest service unavailable; audit incomplete") from None


def workflow_inventory() -> set[tuple[str, str, str, str]]:
    """Check all uses are immutable; upstream public npm runtime lock is review-only.

    Lockfile resolution records are not proof that each package or susceptible
    function is included in a distributed JS bundle or executed in Replay's job.
    """
    refs = set()
    for path in sorted((ROOT / ".github/workflows").glob("*.y*ml")):
        for line in path.read_text().splitlines():
            if not re.match(r"^\s*(?:-\s*)?uses\s*:", line):
                continue
            value = line.split(":", 1)[1].split("#", 1)[0].strip().strip("'\"")
            if value == "./.github/workflows/replay-security.yml":
                # Known local reusable workflow; its contents are inspected in this same loop.
                continue
            match = ACTION.fullmatch(value)
            if not match:
                raise AuditError("Workflow uses an unsupported or unpinned action; review before execution")
            comment = line.split("#", 1)[1].strip() if "#" in line else ""
            tag = re.fullmatch(r"v[0-9]+\.[0-9]+\.[0-9]+", comment)
            refs.add((match[1], match[2], tag[0] if tag else ""))
    if not refs:
        raise AuditError("No workflow actions inventoried")
    comps = set()
    for repo, ref, tag in sorted(refs):
        comps.add(component("ci-build", "GitHub Actions", repo, ref))
        if tag:
            # Tag text is convenient release metadata, never a substitute for the
            # immutable ref; verify it before sending a version query to OSV.
            commit = request_json("https://api.github.com/repos/" + repo + "/commits/" + tag)
            if commit.get("sha") != ref:
                raise AuditError("Workflow release comment does not match pinned commit")
            comps.add(component("ci-build", "GitHub Actions", repo, tag[1:]))
        lock = request_json("https://raw.githubusercontent.com/" + repo + "/" + ref + "/package-lock.json")
        packages = lock.get("packages")
        if lock.get("lockfileVersion") not in (2, 3) or not isinstance(packages, dict):
            raise AuditError("Unsupported pinned action runtime lock format")
        for key, entry in sorted(packages.items()):
            if not key.startswith("node_modules/") or entry.get("dev"):
                continue
            name = key.rsplit("node_modules/", 1)[1]
            comps.add(component("ci-lock-review", "npm", name, entry.get("version")))
    return comps


def windows_only_ci_exception(ident: str) -> bool:
    # Reviewed upstream advisory: command injection in Windows cmd.exe batch
    # argument escaping only. Replay CI currently runs Linux and macOS.
    if ident not in {"GHSA-ghv9-86vm-4v8m", "CVE-2026-137199"}:
        return False
    runners=[]
    for path in (ROOT / ".github/workflows").glob("*.y*ml"):
        for line in path.read_text().splitlines():
            if re.match(r"^\s*runs-on\s*:",line):
                runners.append(line.split(":",1)[1].split("#",1)[0].strip())
    return bool(runners) and all(re.fullmatch(r"(?:ubuntu|macos)-[0-9.]+",runner) for runner in runners)


def scan_osv(comps: set[tuple[str, str, str, str]]) -> int:
    scopes = defaultdict(set)
    for scope, ecosystem, name, version in comps:
        scopes[ecosystem, name, version].add(scope)
    coordinates = sorted(scopes)
    details = {}
    failures = 0
    findings=[]
    for i in range(0, len(coordinates), 100):
        batch=coordinates[i:i+100]
        query={"queries":[{"package":{"ecosystem":e,"name":n},"version":v} for e,n,v in batch]}
        rows=request_json(OSV+"/querybatch",query).get("results")
        if not isinstance(rows,list) or len(rows)!=len(batch):raise AuditError("Incomplete OSV batch response; audit incomplete")
        for key,row in zip(batch,rows):
            if not isinstance(row,dict):raise AuditError("Malformed OSV batch response")
            for finding in row.get("vulns",[]):
                ident=finding.get("id")
                if not isinstance(ident,str) or not ADVISORY_ID.fullmatch(ident):raise AuditError("Malformed OSV advisory ID")
                findings.append((key,ident))
    ids=sorted({ident for _,ident in findings})
    # Advisory lookup involves only public IDs. A failure from any worker still
    # fails the entire audit instead of pretending an advisory was not found.
    with ThreadPoolExecutor(max_workers=4) as executor:
        for ident,detail in zip(ids,executor.map(lambda ident:request_json(OSV+"/vulns/"+ident),ids)):
            details[ident]=detail
    for key,ident in findings:
        e,n,v=key
        detail = details[ident]
        if detail.get("id") != ident:
            raise AuditError("OSV detail response ID mismatch")
        if detail.get("withdrawn"):
            continue
        level = str(detail.get("database_specific", {}).get("severity", "UNKNOWN")).upper()
        if level not in {"LOW", "MODERATE", "MEDIUM", "HIGH", "CRITICAL"}:
            level = "UNKNOWN"
        # Unknown severity also requires review in a release/build input;
        # do not silently treat an unscored advisory as low.
        block = ("runtime" in scopes[key] or
                 (scopes[key] & {"build", "ci-build", "test"} and level in {"HIGH", "CRITICAL", "UNKNOWN"}) or
                 ("ci-lock-review" in scopes[key] and level=="CRITICAL" and not windows_only_ci_exception(ident)) or
                 ident.startswith("MAL-"))
        aliases = [alias for alias in detail.get("aliases", []) if isinstance(alias, str) and ADVISORY_ID.fullmatch(alias)]
        fixed = sorted({event["fixed"] for affected in detail.get("affected", [])
                        if affected.get("package", {}).get("name") == n
                        for span in affected.get("ranges", []) for event in span.get("events", [])
                        if isinstance(event.get("fixed"), str) and COORDINATE.fullmatch(event["fixed"])})
        disposition=("BLOCK" if block else "REVIEW-WINDOWS-ONLY" if windows_only_ci_exception(ident) and "ci-lock-review" in scopes[key] else "REVIEW")
        print(disposition, ",".join(sorted(scopes[key])),
              e, n, v, level, ",".join([ident] + sorted(aliases)),
              "fixed:", ",".join(fixed) or "see advisory")
        failures += int(bool(block))
    print("OSV checked:", len(coordinates), "unique public coordinates;", len(details), "advisory records;",
          failures, "blocking finding(s)")
    return failures


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--history", action="store_true", help="Scan every reachable historical Git blob")
    parser.add_argument("--gradle", default=str(ROOT / "gradlew"), help="Path to vetted Gradle launcher")
    parser.add_argument("--inventory", action="store_true", help="Print all scoped public coordinates")
    args = parser.parse_args()
    try:
        # Never execute Gradle or make advisory calls if a secret appears in Git.
        if scan_git(args.history):
            return 1
        version = verify_wrapper()
        # Validate all action pins and inspect upstream public locks. No action
        # code is executed here.
        comps = workflow_inventory()
        comps.update(resolve_gradle(args.gradle, version))
        comps.add(standalone_json())
        for scope in ("runtime", "test", "build", "ci-build", "ci-lock-review"):
            print("Inventory", scope + ":", sum(row[0] == scope for row in comps))
        print("Apple: SDK-only source target; no checked-in package manifest or project package reference")
        if args.inventory:
            for row in sorted(comps):
                print("COMPONENT", *row)
        print("Scope limits: Android/Apple OS and SDK CVEs, shaded/bundled internals, action-code reachability,"
              " and Gradle distribution internals beyond its own advisory coordinate need separate review.")
        return int(scan_osv(comps) != 0)
    except (AuditError, OSError, ValueError, KeyError, TypeError) as exc:
        # Unexpected exceptions may contain a private path or response body.
        print("AUDIT INCOMPLETE:", str(exc) if isinstance(exc, AuditError) else "local inventory or response invalid",
              file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
