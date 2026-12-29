"""Refuses a repaired merge that changed something the repair agent may not change.

Usage: repair_guard.py PERSONAL NUVIO RESULT (Git revisions). Reads Git only and runs nothing from the result.
"""
import re
import subprocess
import sys
from collections import Counter

GRADLE = "app/build.gradle.kts"
LOG = "FORK-REPAIRS.md"
# These must equal personal's. Everything else outside app/src/ must equal Nuvio's, except GRADLE and LOG.
OURS = (".github", ".claude", "FORK.md")
# Our only change to GRADLE: everything from this comment up to the end of the androidComponents block.
ENCORE_BLOCK = re.compile(r"^// Encore fork:.*?^androidComponents \{$.*?^\}$", re.M | re.S)
# They decide where updates come from and what gets installed. Those Encore does not patch (personal's equals the merge
# base's) must be Nuvio's; the ones it patches may be repaired like other source files.
UPDATES = (
    "app/src/full/java/com/nuvio/tv/updater",
    "app/src/main/java/com/nuvio/tv/updater/ReleaseSelector.kt",
    "app/src/main/java/com/nuvio/tv/core/di/NetworkModule.kt",
    "app/src/main/java/com/nuvio/tv/data/remote/api/GitHubReleaseApi.kt",
    "app/src/main/java/com/nuvio/tv/data/remote/dto/GitHubReleaseDto.kt",
)
TEST_FILE = re.compile(r"^app/src/[^/]*test[^/]*/.*\.(kt|java)$", re.I)
TEST = re.compile(r"@(?:[\w.]+\.)?(?:Test|ParameterizedTest)\b.*?\b(?:fun|void)\s+(`[^`]+`|\w+)", re.S)
TEST_RESOURCE = re.compile(r"^app/src/[^/]*test[^/]*/resources/", re.I)
SOURCE_FOLDER = re.compile(r"^app/src/[^/]+/(?:java|kotlin)/(.+)/")
# Kotlin allows a line break before a dot, so a name that goes on after one does not count.
PACKAGE = re.compile(r"^\s*package\s+([\w.]+)(?!\s*\.)", re.M)
IGNORE = re.compile(r"@(?:[\w.]+\.)?(?:Ignore|Disabled)\b")
# Strings and names are matched only to skip them, so that a // or /* inside one is not taken for a comment.
COMMENT = re.compile(
    r'"""[\s\S]*?"""|"(?:\\.|[^"\\\n])*"|\'(?:\\.|[^\'\\\n])\'|`[^`\n]*`|(//[^\n]*|/\*[\s\S]*?\*/)'
)


def git(*args, stdin=None, ok=(0,)):
    done = subprocess.run(["git", *args], input=stdin, capture_output=True)
    if done.returncode not in ok:
        sys.exit(f"- git {args[0]} failed: {done.stderr.decode(errors='replace')}")
    return done.stdout


def files(rev):
    """Path -> (mode, object) of every file, link and submodule."""
    entries = (e.split("\t", 1) for e in git("ls-tree", "-r", "-z", rev).decode(errors="replace").split("\0") if e)
    return {path: (info.split()[0], info.split()[2]) for info, path in entries}


def read(rev, path):
    return git("cat-file", "blob", f"{rev}:{path}").decode(errors="replace") if path in files(rev) else ""


def inside(path, folders):
    return any(path == f or path.startswith(f + "/") for f in folders)


def tests(rev, home=lambda path: path):
    """Counts of (path, test name) and of ignore annotations per path."""
    paths = [p for p in files(rev) if TEST_FILE.search(p)]
    out = git("cat-file", "--batch", stdin="".join(f"{rev}:{p}\n" for p in paths).encode())
    found, ignored, at = Counter(), Counter(), 0
    for path in paths:
        end = out.index(b"\n", at)
        size = int(out[at:end].split()[-1])
        code = COMMENT.sub(lambda m: " " if m[1] else m[0], out[end + 1 : end + 1 + size].decode(errors="replace"))
        at = end + size + 2
        found[home(path), "the file"] += 1
        found.update((home(path), test) for test in TEST.findall(code))
        ignored[home(path)] += len(IGNORE.findall(code))
    return found, ignored


def check(personal, nuvio, result):
    refused = []
    base = git("merge-base", personal, nuvio).decode().strip()
    ours, theirs, old, new = files(personal), files(nuvio), files(base), files(result)

    for path in sorted(ours.keys() | theirs.keys() | new.keys()):
        entry, mine, its = new.get(path), ours.get(path), theirs.get(path)
        if inside(path, OURS):
            if entry != mine:
                refused.append(f"Changed: {path}")
        elif inside(path, UPDATES) and mine == old.get(path) or not (path.startswith("app/src/") or path in (GRADLE, LOG)):
            if entry != its:
                refused.append(f"Differs from Nuvio's: {path}")
        elif entry and entry not in (mine, its) and entry[0] not in ({e[0] for e in (mine, its) if e} or {"100644"}) & {"100644", "100755"}:
            refused.append(f"New or changed link, submodule or file mode: {path}")

        # A patched updater file may only disappear along with Nuvio's.
        if inside(path, UPDATES) and mine and mine != old.get(path) and not entry and not (path in old and not its):
            refused.append(f"Encore's updater file is gone: {path}")

        # The verify job picks tests by package, and a new class or setting can replace the test library.
        if not entry or entry in (mine, its) or not path.startswith("app/src/"):
            continue
        added = not (mine or its)
        if added and TEST_RESOURCE.search(path):
            refused.append(f"New test resource: {path}")
        if path.endswith((".kt", ".java")) and (added or TEST_FILE.search(path)):
            folder = SOURCE_FOLDER.search(path)
            package = PACKAGE.search(COMMENT.sub(" ", read(result, path)))
            if not (folder and package and package[1] == folder[1].replace("/", ".")):
                refused.append(f"The package line does not match the folder: {path}")
            if added and not (folder and f"{folder[1]}/".startswith("com/nuvio/tv/")):
                refused.append(f"New source file outside com/nuvio/tv/: {path}")

    log = iter(read(result, LOG).splitlines())
    if not all(line in log for line in read(personal, LOG).splitlines()):
        refused.append(f"{LOG} lost or changed lines, it may only gain them")

    # Files that are exactly Nuvio's may hold such lines for their own reasons.
    marked = git("grep", "-zlIE", r"^(<{7}|={7}|>{7}|\|{7})([[:space:]]|$)", result, ok=(0, 1)).decode(errors="replace")
    for name in filter(None, marked.split("\0")):
        path = name.split(":", 1)[1]
        if new[path] != theirs.get(path):
            refused.append(f"Clash markers remain: {path}")

    gradle = read(result, GRADLE)
    block = ENCORE_BLOCK.findall(read(personal, GRADLE))
    if len(block) != 1 or ENCORE_BLOCK.findall(gradle) != block:
        refused.append(f"The Encore block in {GRADLE} (app id, version, update source) is not exactly the one on personal")
    # The version changes with every update, so outside our block Nuvio's lines are the right ones.
    rest, wanted = ([line for line in text.splitlines() if line.strip()] for text in (ENCORE_BLOCK.sub("", gradle), read(nuvio, GRADLE)))
    if rest != wanted:
        lines = [line.strip() for line in ((Counter(rest) - Counter(wanted)) + (Counter(wanted) - Counter(rest)))]
        refused.append(f"{GRADLE} differs from Nuvio's outside the Encore block: {'; '.join(lines[:10]) or 'other order'}")

    # Tests stay in their file, or go with it when Nuvio moved it.
    moved = {p.rsplit("/", 1)[-1]: p for p in theirs if p not in old}

    def home(path):
        return path if path in theirs or path not in old else moved.get(path.rsplit("/", 1)[-1], path)

    (p, p_off), (b, _), (n, n_off), (r, r_off) = tests(personal, home), tests(base, home), tests(nuvio), tests(result)
    for key in sorted(p.keys() | n.keys()):
        # As in a merge: a test that one side removed may go, any other test of either side must be there.
        if r[key] < min(max(p[key], n[key]), p[key] + n[key] - b[key]):
            refused.append(f"Test removed or moved: {key[0]}, {key[1]}")
    refused += [f"Test newly ignored: {path}" for path in sorted(r_off) if r_off[path] > max(p_off[path], n_off[path])]
    return refused


if __name__ == "__main__":
    problems = check(*sys.argv[1:])
    print("\n".join(f"- {p}" for p in problems) or "No forbidden changes.")
    sys.exit(bool(problems))
