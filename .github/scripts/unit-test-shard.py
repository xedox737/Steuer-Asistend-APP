#!/usr/bin/env python3
"""Print the Gradle --tests filters for one shard of the JVM unit test classes.

The unit test stage runs as parallel CI jobs so that no single Gradle invocation
exceeds the step limit. Sharding is derived from the checked-in test sources and
is deterministic, so every test class runs in exactly one shard and none is
silently dropped.
"""
import argparse
from pathlib import Path
import re

ROOT = Path("app/src/test/java")
DECLARATION = re.compile(r"^(?:internal |private |public )?(?:abstract |open )?(?:class|object)\s+(\w+)", re.M)


def test_classes(root=ROOT):
    """Every top-level class declared in a source file that contains @Test."""
    classes = set()
    for path in sorted(list(root.rglob("*.kt")) + list(root.rglob("*.java"))):
        text = path.read_text(encoding="utf-8")
        if "@Test" not in text:
            continue
        package = ".".join(path.relative_to(root).parts[:-1])
        for name in DECLARATION.findall(text):
            classes.add(f"{package}.{name}" if package else name)
    return sorted(classes)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--shard", type=int, required=True)
    parser.add_argument("--total", type=int, required=True)
    arguments = parser.parse_args()
    classes = test_classes()
    if not classes or not 1 <= arguments.shard <= arguments.total:
        raise SystemExit(f"Invalid shard {arguments.shard}/{arguments.total} for {len(classes)} test classes")
    for name in classes[arguments.shard - 1::arguments.total]:
        print(name)
