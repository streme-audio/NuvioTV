"""Refuses a repaired merge that changed something the repair agent may not change.

Usage: repair_guard.py PERSONAL NUVIO RESULT (Git revisions). Reads Git only and runs nothing from the result.
"""
import re
import subprocess
import sys
from collections import Counter

GRADLE = "app/build.gradle.kts"
# Our only change to that file: everything from this comment up to the end of the androidComponents block.
ENCORE_BLOCK = re.compile(r"^// Encore fork:.*?^androidComponents \{$.*?^\}$", re.M | re.S)
SETTINGS = re.compile(
    r"signing|key(store|alias|password)|store(file|password)|application_?id|version_?(code|name)"
    r"|GITHUB_(OWNER|REPO)|IN_APP_UPDATES|encore|onVariants|ignoreFailures|testOptions|<Test>",
    re.I,
)
TEST_FILE = re.compile(r"(^|/)src/[^/]*test[^/]*/.*\.(kt|java)$|^scripts/tests/.*\.py$", re.I)
TEST = re.compile(r"@(?:[\w.]+\.)?(?:Test|ParameterizedTest)\b.*?\b(?:fun|void)\s+(`[^`]+`|\w+)", re.S)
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


def read(rev, path):
    """The text of a normal file, or None."""
    entry = git("ls-tree", rev, "--", path)
    return git("cat-file", "blob", f"{rev}:{path}").decode(errors="replace") if entry.startswith(b"100") else None


def changed(old, new, *paths):
    return [p.decode(errors="replace") for p in git("diff-tree", "-r", "-z", "--name-only", old, new, "--", *paths).split(b"\0") if p]


def tests(rev):
    """Counts of (file name, test name) and of ignore annotations. File names without folders, as Nuvio moves files."""
    paths = [p for p in git("ls-tree", "-r", "-z", "--name-only", rev).decode(errors="replace").split("\0") if TEST_FILE.search(p)]
    out = git("cat-file", "--batch", stdin="".join(f"{rev}:{p}\n" for p in paths).encode())
    found, ignored, at = Counter(), Counter(), 0
    for path in paths:
        end = out.index(b"\n", at)
        size = int(out[at:end].split()[-1])
        text = out[end + 1 : end + 1 + size].decode(errors="replace")
        at = end + size + 2
        name = path.rsplit("/", 1)[-1]
        code = COMMENT.sub(lambda m: " " if m[1] else m[0], text)
        found[name, "the file"] += 1
        found.update((name, test) for test in TEST.findall(code))
        ignored[name] += len(IGNORE.findall(code))
    return found, ignored


def settings(text):
    return [line.strip() for line in ENCORE_BLOCK.sub("", text).splitlines() if SETTINGS.search(line)]


def check(personal, nuvio, result):
    refused = [f"Changed: {p}" for p in changed(personal, result, ".github", ".claude", "FORK.md")]

    log = iter((read(result, "FORK-REPAIRS.md") or "").splitlines())
    if not all(line in log for line in (read(personal, "FORK-REPAIRS.md") or "").splitlines()):
        refused.append("FORK-REPAIRS.md lost or changed lines, it may only gain them")

    # Files that are exactly Nuvio's may hold such lines for their own reasons.
    from_encore = set(changed(nuvio, result))
    marked = git("grep", "-zlIE", r"^(<{7}|={7}|>{7}|\|{7})([[:space:]]|$)", result, ok=(0, 1)).decode(errors="replace")
    for name in filter(None, marked.split("\0")):
        path = name.split(":", 1)[1]
        if path in from_encore:
            refused.append(f"Clash markers remain: {path}")

    ours, theirs, new = (read(rev, GRADLE) or "" for rev in (personal, nuvio, result))
    block = ENCORE_BLOCK.findall(ours)
    if len(block) != 1 or ENCORE_BLOCK.findall(new) != block:
        refused.append(f"The Encore block in {GRADLE} (app id, version, update source) is not exactly the one on personal")
    # The version itself has to change with every update, so outside our block Nuvio's lines are the right ones.
    if settings(new) != settings(theirs):
        different = sorted((Counter(settings(new)) - Counter(settings(theirs))) + (Counter(settings(theirs)) - Counter(settings(new))))
        refused.append(f"Signing, app id, version, update or test settings in {GRADLE} differ from Nuvio's: {'; '.join(different) or 'other order'}")

    base = git("merge-base", personal, nuvio).decode().strip()
    (p, p_off), (n, n_off), (b, _), (r, r_off) = (tests(rev) for rev in (personal, nuvio, base, result))
    for key in sorted(p.keys() | n.keys()):
        # As in a merge: a test that one side removed may go, any other test of either side must be there.
        if r[key] < min(max(p[key], n[key]), p[key] + n[key] - b[key]):
            refused.append(f"Test removed: {key[0]}, {key[1]}")
    refused += [f"Test newly ignored: {name}" for name in sorted(r_off) if r_off[name] > max(p_off[name], n_off[name])]
    return refused


if __name__ == "__main__":
    problems = check(*sys.argv[1:])
    print("\n".join(f"- {p}" for p in problems) or "No forbidden changes.")
    sys.exit(bool(problems))
