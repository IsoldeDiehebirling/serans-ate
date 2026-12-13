"""Check English coverage and formatting of native Android string resources."""

from collections import Counter
from pathlib import Path
import re
import sys
from xml.etree import ElementTree


RESOURCES = Path(__file__).resolve().parents[1] / "res"
FORMAT_ARG = re.compile(r"%(?!%)(?:(\d+)\$)?([sdfoxegc])")


def load(locale):
    strings = {}
    names = set()
    for file in sorted((RESOURCES / locale).glob("*.xml")):
        for node in ElementTree.parse(file).getroot().findall("string"):
            name = node.attrib["name"]
            if name in names:
                raise ValueError(f"{locale}: duplicate string {name} in {file.name}")
            names.add(name)
            if node.attrib.get("translatable") != "false":
                strings[name] = "".join(node.itertext())
    return strings


def format_arguments(text):
    return Counter(FORMAT_ARG.findall(text.replace("%%", "")))


def main():
    base = load("values")
    english = load("values-en")
    issues = [f"Missing English resource: {name}" for name in sorted(base.keys() - english.keys())]
    for name in sorted(base.keys() & english.keys()):
        if not english[name].strip():
            issues.append(f"Empty English resource: {name}")
        if format_arguments(base[name]) != format_arguments(english[name]):
            issues.append(f"Format arguments differ for {name}")
    if issues:
        print("\n".join(issues), file=sys.stderr)
        return 1
    print(f"Native resources: {len(base)} translated strings; no missing English entries or format mismatches.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
