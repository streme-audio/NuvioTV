"""Self-check of repair_guard.py on a small made-up repository. Run by the verify jobs before the real check."""
import subprocess
import sys
import tempfile
from pathlib import Path

GUARD = Path(__file__).with_name("repair_guard.py").resolve()
GRADLE = "app/build.gradle.kts"
TESTS = "app/src/test/java/com/nuvio/tv/"
CODE = "app/src/main/java/com/nuvio/tv/"
UPDATER = "app/src/full/java/com/nuvio/tv/updater/UpdateRepository.kt"
PATCHED = "app/src/full/java/com/nuvio/tv/updater/ApkInstaller.kt"
OWN = "app/src/full/java/com/nuvio/tv/updater/Progress.kt"
DROPPED = "app/src/full/java/com/nuvio/tv/updater/Dropped.kt"
BLOCK = '// Encore fork: identity.\nandroidComponents {\n    variant.applicationId.set("encore")\n}\n'


def gradle(version, block="", extra=""):
    return f'versionName = "{version}"\nsigningConfig = release\n\n{block}\nend = 1\n{extra}'


def test_class(*tests, extra=""):
    return 'val mime = "*/*"\n' + extra + "".join(f"@Test\nfun {t}() = Unit\n" for t in tests)


with tempfile.TemporaryDirectory() as folder:

    def git(*args):
        return subprocess.run(
            ["git", "-c", "core.autocrlf=false", *args], cwd=folder, check=True, capture_output=True, text=True
        ).stdout.strip()

    def commit(files, *parents):
        """Commits exactly these files: path -> text, or (mode, text). Source files without a package line get the right one."""
        git("rm", "-rqf", "--cached", "--ignore-unmatch", ".")
        for path, text in files.items():
            mode, text = text if isinstance(text, tuple) else ("100644", text)
            if path.endswith((".kt", ".java")) and mode.startswith("100") and "package " not in text:
                text = f"package {path.split('/java/')[1].rsplit('/', 1)[0].replace('/', '.')}\n{text}"
            Path(folder, "blob").write_text(text, encoding="utf-8", newline="\n")
            blob = root if mode == "160000" else git("hash-object", "-w", "blob")
            git("update-index", "--add", "--cacheinfo", f"{mode},{blob},{path}")
        return git("commit-tree", git("write-tree"), "-m", "x", *(a for p in parents for a in ("-p", p)))

    git("init", "-q")
    git("config", "user.name", "x")
    git("config", "user.email", "x@invalid")
    build = {"build.gradle.kts": "plugins\n", "gradle/wrapper/gradle-wrapper.properties": "url=1\n", "gradlew": ("100755", "run\n")}
    base = {
        **build, GRADLE: gradle("1.0.0"), CODE + "Hero.kt": "old\n", UPDATER: "owner\n", PATCHED: "old\n", DROPPED: "old\n",
        TESTS + "ATest.kt": test_class("a", "dropped"), TESTS + "GoneTest.kt": test_class("gone"),
        TESTS + "old/MovedTest.kt": test_class("m"), TESTS + "updater/VersionUtilsTest.kt": test_class("v"),
    }
    own = {".github/build.yml": "ours\n", ".claude/agents/fork-repair.md": "rules\n", "FORK.md": "fork\n", "FORK-REPAIRS.md": "# Log\n\nformat\n"}
    ours = {
        **base, **own, GRADLE: gradle("1.0.0", BLOCK), CODE + "Hero.kt": "ours\n", PATCHED: "ours\n", DROPPED: "ours\n", OWN: "own\n", TESTS + "EncoreTest.kt": test_class("`shows ratings`"),
        TESTS + "old/MovedTest.kt": test_class("m", "`ours in a moved file`"), TESTS + "updater/VersionUtilsTest.kt": test_class("v", "personal"),
    }
    # Nuvio changes its build, removes a test and a test file, moves another, and has a line like a clash marker.
    theirs = {
        **build, "gradle/wrapper/gradle-wrapper.properties": "url=2\n", "NOTES.md": "Title\n=======\n", ".github/nuvio.yml": "theirs\n",
        GRADLE: gradle("1.1.0"), CODE + "Hero.kt": "theirs\n", UPDATER: "owner 2\n", PATCHED: "theirs\n",
        TESTS + "ATest.kt": test_class("a", "b"), TESTS + "new/MovedTest.kt": test_class("m"), TESTS + "updater/VersionUtilsTest.kt": test_class("v"),
    }
    good = {
        **{k: v for k, v in theirs.items() if k != ".github/nuvio.yml"}, **own, "FORK-REPAIRS.md": "# Log\n\nformat\n\n## 1.1.0\n",
        GRADLE: gradle("1.1.0", BLOCK + "\n\n"), CODE + "Hero.kt": "both\n", PATCHED: "both\n", OWN: "own\n", CODE + "New.kt": "new\n", TESTS + "NewTest.kt": test_class("n"),
        TESTS + "EncoreTest.kt": test_class("`shows ratings`", "more"), TESTS + "new/MovedTest.kt": test_class("m", "`ours in a moved file`"),
        TESTS + "updater/VersionUtilsTest.kt": test_class("v", "personal"),
    }

    root = commit(base)
    personal, nuvio = commit(ours, root), commit(theirs, root)

    def verdict(files):
        done = subprocess.run([sys.executable, "-I", GUARD, personal, nuvio, commit(files)], cwd=folder, capture_output=True, text=True)
        assert done.returncode in (0, 1) and not done.stderr, done.stderr
        return done.stdout

    def moved(old, new):
        return {(new if path == old else path): text for path, text in good.items()}

    def without(path):
        return {k: v for k, v in good.items() if k != path}

    for files in (good, {**good, OWN: "adapted\n"}):
        assert verdict(files) == "No forbidden changes.\n", verdict(files)
    refused = {
        "workflow changed": ({**good, ".github/build.yml": "x\n"}, "Changed: .github/build.yml"),
        "Nuvio's workflow kept": ({**good, ".github/nuvio.yml": "theirs\n"}, "Changed: .github/nuvio.yml"),
        "agent instructions": ({**good, ".claude/agents/fork-repair.md": "x\n"}, "Changed: .claude/"),
        "FORK.md": ({**good, "FORK.md": "x\n"}, "Changed: FORK.md"),
        "log rewritten": ({**good, "FORK-REPAIRS.md": "# Log\n\n## 1.1.0\n"}, "FORK-REPAIRS.md"),
        "log deleted": (without("FORK-REPAIRS.md"), "FORK-REPAIRS.md"),
        "ignoreFailures in the root build file": ({**good, "build.gradle.kts": "plugins\nignoreFailures = true\n"}, "Differs from Nuvio's: build.gradle.kts"),
        "new buildSrc": ({**good, "buildSrc/build.gradle.kts": "x\n"}, "Differs from Nuvio's: buildSrc/build.gradle.kts"),
        "Gradle wrapper": ({**good, "gradle/wrapper/gradle-wrapper.properties": "url=3\n"}, "Differs from Nuvio's: gradle/wrapper/"),
        "old Gradle wrapper kept": ({**good, "gradle/wrapper/gradle-wrapper.properties": "url=1\n"}, "Differs from Nuvio's: gradle/wrapper/"),
        "mode outside app/src": ({**good, "gradlew": "run\n"}, "Differs from Nuvio's: gradlew"),
        "new file in app/": ({**good, "app/x.pro": "x\n"}, "Differs from Nuvio's: app/x.pro"),
        "Nuvio's file deleted": (without("NOTES.md"), "Differs from Nuvio's: NOTES.md"),
        "update source": ({**good, UPDATER: "someone else\n"}, f"Differs from Nuvio's: {UPDATER}"),
        "new updater file": ({**good, "app/src/full/java/com/nuvio/tv/updater/X.kt": "x\n"}, "Differs from Nuvio's: app/src/full/java/com/nuvio/tv/updater/X.kt"),
        "release API": ({**good, CODE + "data/remote/api/GitHubReleaseApi.kt": "x\n"}, "Differs from Nuvio's: " + CODE + "data/remote/api/"),
        "network module": ({**good, CODE + "core/di/NetworkModule.kt": "x\n"}, "Differs from Nuvio's: " + CODE + "core/di/"),
        "clash markers in a patched updater file": ({**good, PATCHED: "<<<<<<< HEAD\nours\n=======\ntheirs\n>>>>>>> x\n"}, f"Clash markers remain: {PATCHED}"),
        "patched updater file gone": (without(PATCHED), f"Encore's updater file is gone: {PATCHED}"),
        "our updater file gone": (without(OWN), f"Encore's updater file is gone: {OWN}"),
        "symbolic link": ({**good, CODE + "Link.kt": ("120000", "/etc/passwd")}, f"link, submodule or file mode: {CODE}Link.kt"),
        "file became a link": ({**good, CODE + "Hero.kt": ("120000", "/etc/passwd")}, f"link, submodule or file mode: {CODE}Hero.kt"),
        "submodule": ({**good, "app/src/main/lib": ("160000", "")}, "link, submodule or file mode: app/src/main/lib"),
        "file mode": ({**good, CODE + "Hero.kt": ("100755", "both\n")}, f"link, submodule or file mode: {CODE}Hero.kt"),
        "clash markers": ({**good, CODE + "Hero.kt": "<<<<<<< HEAD\nours\n=======\ntheirs\n>>>>>>> x\n"}, "Clash markers remain"),
        "one marker left": ({**good, CODE + "Hero.kt": "both\n=======\n"}, "Clash markers remain"),
        "app id": ({**good, GRADLE: gradle("1.1.0", BLOCK.replace('"encore"', '"other"'))}, "Encore block"),
        "block dropped": ({**good, GRADLE: gradle("1.1.0")}, "Encore block"),
        "old version kept": ({**good, GRADLE: gradle("1.0.0", BLOCK)}, 'versionName = "1.0.0"'),
        "signing": ({**good, GRADLE: gradle("1.1.0", BLOCK).replace("= release", "= debug")}, "signingConfig = debug"),
        "second app id": ({**good, GRADLE: gradle("1.1.0", BLOCK, 'applicationId = "x"\n')}, 'applicationId = "x"'),
        "test task disabled": ({**good, GRADLE: gradle("1.1.0", BLOCK, 'tasks.matching { "UnitTest" in it.name }.configureEach { enabled = false }\n')}, "enabled = false"),
        "our test file gone": (without(TESTS + "EncoreTest.kt"), f"Test removed or moved: {TESTS}EncoreTest.kt, `shows ratings`"),
        "our test file moved": (moved(TESTS + "EncoreTest.kt", TESTS + "other/EncoreTest.kt"), f"Test removed or moved: {TESTS}EncoreTest.kt"),
        "VersionUtilsTest moved": (moved(TESTS + "updater/VersionUtilsTest.kt", TESTS + "x/VersionUtilsTest.kt"), f"Test removed or moved: {TESTS}updater/VersionUtilsTest.kt"),
        "tests emptied into a copy": (
            {**moved(TESTS + "updater/VersionUtilsTest.kt", TESTS + "x/VersionUtilsTest.kt"), TESTS + "updater/VersionUtilsTest.kt": test_class()},
            f"Test removed or moved: {TESTS}updater/VersionUtilsTest.kt, v",
        ),
        "tests in another package": (
            {**good, TESTS + "updater/VersionUtilsTest.kt": "package com.nuvio.tv.other\n" + test_class("v", "personal")},
            f"package line does not match the folder: {TESTS}updater/VersionUtilsTest.kt",
        ),
        "right package only in a string": (
            {**good, TESTS + "ATest.kt": '@file:Suppress("""\npackage com.nuvio.tv\n""")\npackage other\n' + test_class("a", "b")},
            f"package line does not match the folder: {TESTS}ATest.kt",
        ),
        "package name goes on after a line break": (
            {**good, TESTS + "ATest.kt": "package com.nuvio.tv\n.other\n" + test_class("a", "b")},
            f"package line does not match the folder: {TESTS}ATest.kt",
        ),
        "replaced test library": ({**good, "app/src/test/java/org/junit/Assert.java": "x\n"}, "outside com/nuvio/tv/: app/src/test/java/org/junit/Assert.java"),
        "replaced test library in main": ({**good, CODE + "Assert.kt": "package org.junit\n"}, f"package line does not match the folder: {CODE}Assert.kt"),
        "test settings": ({**good, "app/src/test/resources/robolectric.properties": "x\n"}, "New test resource: app/src/test/resources/robolectric.properties"),
        "our test lost in a file Nuvio moved": ({**good, TESTS + "new/MovedTest.kt": test_class("m")}, "MovedTest.kt, `ours in a moved file`"),
        "Nuvio's test gone": ({**good, TESTS + "ATest.kt": test_class("a")}, "ATest.kt, b"),
        "test commented out": ({**good, TESTS + "ATest.kt": test_class("a") + "/*\n@Test\nfun b() = Unit\n*/\n"}, "ATest.kt, b"),
        "test ignored": ({**good, TESTS + "ATest.kt": test_class("a", "b", extra="@org.junit.Ignore\n")}, "Test newly ignored"),
    }
    for name, (files, expected) in refused.items():
        output = verdict(files)
        assert expected in output, f"{name}: {output}"
print(f"The guard passed its self-check: 2 good repairs accepted, {len(refused)} bad ones refused.")
