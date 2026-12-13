"""Catch duplicate values in the numeric dispatch domains used by SERANS-ATE."""

from collections import defaultdict
from dataclasses import dataclass
from pathlib import Path
import re
import sys


ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "src" / "local" / "seransate"

# Blanking comments and literals keeps the declarations' original line numbers.
IGNORED = re.compile(r'//[^\n]*|/\*[\s\S]*?\*/|"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'')
DECLARATION = re.compile(r"\bstatic\s+final\s+int\s+([A-Z][A-Z0-9_]*)\s*=\s*([^;]+);")
INTEGER = re.compile(r"[+-]?\s*(?:0[xX][0-9a-fA-F_]+|0[bB][01_]+|[0-9][0-9_]*)")


@dataclass(frozen=True)
class Constant:
    name: str
    expression: str
    location: str


def strip_comments_and_literals(text):
    return IGNORED.sub(lambda match: re.sub(r"[^\n]", " ", match[0]), text)


def declarations(java, filename):
    constants = {}
    for match in DECLARATION.finditer(java):
        line = java.count("\n", 0, match.start()) + 1
        constants[match[1]] = Constant(match[1], match[2].strip(), f"{filename}:{line}")
    return constants


def integer_value(expression, constants, seen=frozenset()):
    """Read a Java integer literal or a same-file constant alias."""
    if expression in constants:
        if expression in seen:
            raise ValueError("cyclic alias")
        return integer_value(constants[expression].expression, constants, seen | {expression})
    if not INTEGER.fullmatch(expression):
        raise ValueError("cannot resolve integer value")
    digits = re.sub(r"[\s_]", "", expression)
    unsigned = digits.lstrip("+-")
    if unsigned.startswith(("0x", "0X", "0b", "0B")):
        value = int(unsigned, 0)
    elif unsigned.startswith("0"):
        value = int(unsigned, 8)
    else:
        return int(digits, 10)
    if value > 0xffffffff:
        raise ValueError("integer literal exceeds 32 bits")
    if digits.startswith("-"):
        value = -value
    # Java interprets nondecimal int literals as a signed 32-bit value.
    return (value + 0x80000000) % 0x100000000 - 0x80000000


def block(java, start):
    depth = 1
    for brace in re.finditer(r"[{}]", java[start:]):
        depth += 1 if brace[0] == "{" else -1
        if depth == 0:
            return java[start:start + brace.start()]
    raise ValueError("unclosed dispatch block")


def request_names(java, method):
    """Find the request codes whose branches share an Android result callback."""
    header = re.search(r"\b(?:void|boolean)\s+" + method
                       + r"\s*\(\s*int\s+(\w+)\b[^)]*\)\s*{", java)
    if header is None:
        raise ValueError(f"cannot find request callback {method}")
    body = block(java, header.end())
    parameter = r"\b" + re.escape(header[1]) + r"\b"
    name = r"\b([A-Z][A-Z0-9_]*)\b"
    names = set(re.findall(parameter + r"\s*(?:==|!=)\s*" + name, body))
    names.update(re.findall(name + r"\s*(?:==|!=)\s*" + parameter, body))
    for switch in re.finditer(r"\bswitch\s*\(\s*" + parameter + r"\s*\)\s*{", body):
        names.update(re.findall(r"\bcase\s+" + name + r"\s*:", block(body, switch.end())))
    if not names:
        raise ValueError(f"no named request codes found in {method}")
    return sorted(names)


def check_domain(label, groups, errors):
    by_value = defaultdict(list)
    for constants, names in groups:
        for name in names:
            constant = constants.get(name)
            if constant is None:
                errors.append(f"{label}: cannot find the declaration of {name}.")
                continue
            try:
                value = integer_value(constant.expression, constants)
            except ValueError as error:
                errors.append(f"{label}: {constant.location}: {constant.name}: {error}.")
                continue
            by_value[value].append(constant)
    for value, entries in sorted(by_value.items()):
        if len(entries) > 1:
            locations = ", ".join(f"{entry.name} ({entry.location})" for entry in entries)
            errors.append(f"{label}: value {value} is shared by {locations}.")
    return sum(len(entries) for entries in by_value.values())


def main():
    errors = []
    probe_java = strip_comments_and_literals((SOURCE / "ProbeActivity.java").read_text(encoding="utf-8-sig"))
    card_java = strip_comments_and_literals((SOURCE / "FloatingCard.java").read_text(encoding="utf-8-sig"))
    update_java = strip_comments_and_literals((SOURCE / "AppUpdates.java").read_text(encoding="utf-8-sig"))
    probe = declarations(probe_java, "ProbeActivity.java")
    card = declarations(card_java, "FloatingCard.java")
    update = declarations(update_java, "AppUpdates.java")

    # The newer overlay uses an enum. Still catch a T1-01 collision if legacy
    # numeric touch actions return, while leaving the TOUCH_DP size alone.
    touch_owners = [(owner, [name for name in owner if name.startswith("TOUCH_") and not name.endswith("_DP")])
                    for owner in (probe, card)]
    count = check_domain("Overlay touch actions", touch_owners, errors)
    count += check_domain("Capture modes", [(card, ("CAPTURE_NONE", "CAPTURE_SKIPPED", "CAPTURE_SECURE"))],
                          errors)
    try:
        # ProbeActivity forwards these activity results to AppUpdates before its
        # own dispatch, so both classes must share one request-code domain.
        count += check_domain("Activity result request codes",
                              [(probe, request_names(probe_java, "onActivityResult")),
                               (update, request_names(update_java, "onResult"))], errors)
        count += check_domain("Runtime permission request codes",
                              [(probe, request_names(probe_java, "onRequestPermissionsResult"))], errors)
    except ValueError as error:
        errors.append(str(error))

    if errors:
        for error in errors:
            print(error, file=sys.stderr)
        return 1
    print(f"No duplicate dispatch values across {count} constants.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
