#!/usr/bin/env python3
"""Rebuild the pinned MIT lunar dependency if Maven/release downloads are unavailable."""
import concurrent.futures
import hashlib
import json
import pathlib
import subprocess
import tempfile

ROOT = pathlib.Path(__file__).resolve().parents[1]
TREE = "9e1245dfb13bdca9b43100534e2796f36819ca46"


def main():
    # verify Git blob hashes before compiling unmodified upstream sources.
    with tempfile.TemporaryDirectory(prefix="calendar-lunar-") as temporary:
        work = pathlib.Path(temporary)
        manifest = work / "tree.json"
        subprocess.run(["curl", "-fsSL", "--retry", "2", "-o", str(manifest),
                        f"https://api.github.com/repos/6tail/lunar-java/git/trees/{TREE}?recursive=1"], check=True)
        tree = json.loads(manifest.read_text())
        assert tree["sha"] == TREE and not tree.get("truncated")
        sources = [entry for entry in tree["tree"]
                   if entry["path"].startswith("src/main/java/") and entry["path"].endswith(".java")]

        def fetch(entry):
            target = work / entry["path"]
            target.parent.mkdir(parents=True, exist_ok=True)
            subprocess.run(["curl", "-fsSL", "--retry", "2", "--max-time", "60", "-o", str(target),
                            "https://raw.githubusercontent.com/6tail/lunar-java/v1.7.8/" + entry["path"]], check=True)
            content = target.read_bytes()
            digest = hashlib.sha1(b"blob " + str(len(content)).encode() + b"\0" + content).hexdigest()
            assert digest == entry["sha"], f"Upstream source hash mismatch: {entry['path']}"
            return str(target)

        with concurrent.futures.ThreadPoolExecutor(max_workers=6) as pool:
            paths = list(pool.map(fetch, sources))
        classes = work / "classes"
        classes.mkdir()
        subprocess.run(["javac", "--release", "8", "-encoding", "UTF-8", "-d", str(classes)] + paths, check=True)
        destination = ROOT / "app/libs/lunar-1.7.8.jar"
        destination.parent.mkdir(parents=True, exist_ok=True)
        subprocess.run(["jar", "--create", "--file", str(destination), "--date=2026-11-05T00:00:00Z",
                        "-C", str(classes), ".", "-C", str(ROOT / "app/src/main/assets/licenses"), "lunar-MIT.txt"], check=True)
        print(hashlib.sha256(destination.read_bytes()).hexdigest(), destination)


if __name__ == "__main__":
    main()
