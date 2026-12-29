"""Self-check of repair_guard.py on a small made-up repository. Run by the verify job before the real check."""
import subprocess
import sys
import tempfile
from pathlib import Path

GUARD = Path(__file__).with_name("repair_guard.py").resolve()
GRADLE = "app/build.gradle.kts"
TESTS = "app/src/test/java/"
BLOCK = '// Encore fork: identity.\nandroidComponents {\n    variant.applicationId.set("encore")\n}\n'


def gradle(version, block=""):
    return f'versionName = "{version}"\nsigningConfig = release\n{block}end = 1\n'


def test_class(*tests, extra=""):
    return 'val mime = "*/*"\n' + extra + "".join(f"@Test\nfun {t}() = Unit\n" for t in tests)


with tempfile.TemporaryDirectory() as folder:

    def git(*args):
        return subprocess.run(
            ["git", "-c", "core.autocrlf=false", *args], cwd=folder, check=True, capture_output=True, text=True
        ).stdout.strip()

    def commit(files, *parents):
        """Commits exactly these files."""
        git("rm", "-rqf", "--cached", "--ignore-unmatch", ".")
        for path, text in files.items():
            blob = Path(folder, "blob")
            blob.write_text(text, encoding="utf-8", newline="\n")
            git("update-index", "--add", "--cacheinfo", f"100644,{git('hash-object', '-w', 'blob')},{path}")
        return git("commit-tree", git("write-tree"), "-m", "x", *(a for p in parents for a in ("-p", p)))

    git("init", "-q")
    git("config", "user.name", "x")
    git("config", "user.email", "x@invalid")
    base = {GRADLE: gradle("1.0.0"), "Hero.kt": "old\n", TESTS + "ATest.kt": test_class("a", "dropped"), TESTS + "old/GoneTest.kt": test_class("gone")}
    own = {".github/build.yml": "ours\n", ".claude/agents/fork-repair.md": "rules\n", "FORK.md": "fork\n", "FORK-REPAIRS.md": "# Log\n\nformat\n"}
    ours = {**base, **own, GRADLE: gradle("1.0.0", BLOCK), "Hero.kt": "ours\n", TESTS + "old/EncoreTest.kt": test_class("`shows ratings`")}
    # Nuvio removes a test and a test file, and has a file with a line like a clash marker.
    theirs = {GRADLE: gradle("1.1.0"), "Hero.kt": "theirs\n", "NOTES.md": "Title\n=======\n", TESTS + "ATest.kt": test_class("a", "b")}
    good = {**theirs, **own, GRADLE: gradle("1.1.0", BLOCK), "Hero.kt": "both\n", "FORK-REPAIRS.md": "# Log\n\nformat\n\n## 1.1.0\n",
            TESTS + "new/EncoreTest.kt": test_class("`shows ratings`", "more")}

    root = commit(base)
    personal, nuvio = commit(ours, root), commit(theirs, root)

    def verdict(files):
        done = subprocess.run([sys.executable, "-I", GUARD, personal, nuvio, commit(files)], cwd=folder, capture_output=True, text=True)
        assert done.returncode in (0, 1) and not done.stderr, done.stderr
        return done.stdout

    def without(path):
        return {k: v for k, v in good.items() if k != path}

    assert verdict(good) == "No forbidden changes.\n", verdict(good)
    refused = {
        "workflow changed": ({**good, ".github/build.yml": "x\n"}, "Changed: .github/build.yml"),
        "workflow added": ({**good, ".github/new.yml": "x\n"}, "Changed: .github/new.yml"),
        "agent instructions": ({**good, ".claude/agents/fork-repair.md": "x\n"}, "Changed: .claude/"),
        "FORK.md": ({**good, "FORK.md": "x\n"}, "Changed: FORK.md"),
        "log rewritten": ({**good, "FORK-REPAIRS.md": "# Log\n\n## 1.1.0\n"}, "FORK-REPAIRS.md"),
        "log deleted": (without("FORK-REPAIRS.md"), "FORK-REPAIRS.md"),
        "clash markers": ({**good, "Hero.kt": "<<<<<<< HEAD\nours\n=======\ntheirs\n>>>>>>> x\n"}, "Clash markers remain: Hero.kt"),
        "one marker left": ({**good, "Hero.kt": "both\n=======\n"}, "Clash markers remain: Hero.kt"),
        "app id": ({**good, GRADLE: gradle("1.1.0", BLOCK.replace('"encore"', '"other"'))}, "Encore block"),
        "block dropped": ({**good, GRADLE: gradle("1.1.0")}, "Encore block"),
        "old version kept": ({**good, GRADLE: gradle("1.0.0", BLOCK)}, 'versionName = "1.0.0"'),
        "signing": ({**good, GRADLE: gradle("1.1.0", BLOCK).replace("= release", "= debug")}, "signingConfig = debug"),
        "second app id": ({**good, GRADLE: gradle("1.1.0", BLOCK) + 'applicationId = "x"\n'}, 'applicationId = "x"'),
        "our test file gone": (without(TESTS + "new/EncoreTest.kt"), "Test removed: EncoreTest.kt, `shows ratings`"),
        "Nuvio's test gone": ({**good, TESTS + "ATest.kt": test_class("a")}, "Test removed: ATest.kt, b"),
        "test commented out": ({**good, TESTS + "ATest.kt": test_class("a") + "/*\n@Test\nfun b() = Unit\n*/\n"}, "Test removed: ATest.kt, b"),
        "test ignored": ({**good, TESTS + "ATest.kt": test_class("a", "b", extra="@org.junit.Ignore\n")}, "Test newly ignored: ATest.kt"),
    }
    for name, (files, expected) in refused.items():
        output = verdict(files)
        assert expected in output and output.count("\n- ") < 2, f"{name}: {output}"
print(f"The guard passed its self-check: 1 good repair accepted, {len(refused)} bad ones refused.")
