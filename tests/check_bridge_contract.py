"""Check the bundled WebView bridge contract against the Java and JS declarations."""

from collections import Counter
from pathlib import Path
import re
import sys


ROOT = Path(__file__).resolve().parents[1]
JAVA_ANNOTATION = re.compile(r"^[ \t]*@JavascriptInterface\b", re.MULTILINE)
JAVA_METHOD = re.compile(
    r"^[ \t]*@JavascriptInterface\s+public\s+(\w+)\s+(\w+)\s*\(([^)]*)\)",
    re.MULTILINE,
)
DOC_METHOD = re.compile(r"^\|\s*\x60(\w+)\(([^)]*)\):\s*(\w+)\x60\s*\|", re.MULTILINE)
DOC_CALLBACK = re.compile(r"^\|\s*\x60(__serans\w+)\([^)]*\)\x60\s*\|", re.MULTILINE)
JS_CALLBACK = re.compile(r"\bwindow\.(__serans\w+)\s*=(?!=)")
NATIVE_CALLBACK = re.compile(r"\bwindow\.(__serans\w+)")
JS_LITERAL_CALL = re.compile(r"\b(?:call|read)\(\s*(['\"])(\w+)\1")
JS_DIRECT_CALL = re.compile(r"\bbridge(?:\?\.|\.)(\w+)\b")


def java_type(name):
    return "string" if name == "String" else name


def signature(parameters, result, java=False):
    named_parameters = []
    for parameter in parameters.split(",") if parameters.strip() else ():
        if java:
            java_name, name = parameter.strip().rsplit(maxsplit=1)
            type_name = java_type(java_name.split()[-1])
        else:
            name, type_name = (part.strip() for part in parameter.split(":"))
        named_parameters.append(f"{name}: {type_name}")
    return f"({', '.join(named_parameters)}): {java_type(result) if java else result}"


def check_duplicates(names, section, errors):
    for name, count in sorted(Counter(names).items()):
        if count > 1:
            errors.append(f"{section} declares {name} {count} times.")


def check_names(expected, actual, expected_label, actual_label, errors):
    for name in sorted(set(expected) - set(actual)):
        errors.append(f"{name} exists in {expected_label} and is missing from {actual_label}.")


def main():
    errors = []
    doc = (ROOT / "docs" / "bridge-contract.md").read_text(encoding="utf-8-sig")
    js = (ROOT / "assets" / "web" / "serans.js").read_text(encoding="utf-8-sig")
    native_methods = []
    native_callbacks = set()
    for path in sorted((ROOT / "src").rglob("*.java")):
        java = path.read_text(encoding="utf-8-sig")
        declarations = JAVA_METHOD.findall(java)
        if len(declarations) != len(JAVA_ANNOTATION.findall(java)):
            errors.append(f"Cannot parse all @JavascriptInterface methods in {path.relative_to(ROOT)}.")
        native_methods.extend((name, signature(parameters, result, java=True))
                              for result, name, parameters in declarations)
        native_callbacks.update(NATIVE_CALLBACK.findall(java))

    doc_methods = [(name, signature(parameters, result))
                   for name, parameters, result in DOC_METHOD.findall(doc)]
    check_duplicates((name for name, _ in native_methods), "Java", errors)
    check_duplicates((name for name, _ in doc_methods), "Contract", errors)
    native = dict(native_methods)
    documented = dict(doc_methods)
    if not native:
        errors.append("No Java bridge methods found.")
    check_names(native, documented, "Java", "the contract", errors)
    check_names(documented, native, "the contract", "Java", errors)
    for name in sorted(native.keys() & documented.keys()):
        if native[name] != documented[name]:
            errors.append(f"{name} signature differs. Java: {native[name]}. Contract: {documented[name]}.")

    exported = JS_CALLBACK.findall(js)
    doc_callbacks = DOC_CALLBACK.findall(doc)
    check_duplicates(exported, "Web", errors)
    check_duplicates(doc_callbacks, "Contract", errors)
    if not exported:
        errors.append("No web callbacks found.")
    check_names(exported, doc_callbacks, "the web exports", "the contract", errors)
    check_names(doc_callbacks, exported, "the contract", "the web exports", errors)
    check_names(native_callbacks, exported, "the Java callback references", "the web exports", errors)

    literal_calls = {name for _, name in JS_LITERAL_CALL.findall(js)}
    direct_uses = set(JS_DIRECT_CALL.findall(js))
    check_names(literal_calls | direct_uses, native, "the web bridge calls", "Java", errors)

    if errors:
        print("Bridge contract check failed:", file=sys.stderr)
        for error in errors:
            print(f"- {error}", file=sys.stderr)
        return 1

    print(f"Bridge contract matches: {len(native)} native methods and {len(exported)} web callbacks; 0 missing.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
