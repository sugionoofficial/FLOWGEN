#!/usr/bin/env python3
"""Expose emulator failure context through Checks API when log downloads fail."""
import pathlib
import re
import sys
import xml.etree.ElementTree as ET

root = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else ".")
prefix = "Previous run: " if "previous" in str(root) else ""


def notice(title, text):
    def escape(value):
        return value.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")
    print(f"::notice title={escape(prefix + title)}::{escape(text[:7000])}")


for log in sorted(root.glob("**/gradle.log")):
    text = log.read_text(errors="replace")
    lines = text.splitlines()
    contexts = []
    for index, line in enumerate(lines):
        if re.search(r"What went wrong:|^e: |^> Task .*FAILED|^Caused by:|Tests? .*failed|Execution failed for task", line):
            contexts.append("\n".join(lines[index:index + 10]))
    notice(str(log), "\n\n".join(contexts) if contexts else "\n".join(lines[-45:]))

for report in sorted(root.glob("**/TEST-*.xml")):
    try:
        suite = ET.parse(report).getroot()
    except ET.ParseError:
        continue
    for case in suite.iter("testcase"):
        for failure in list(case.findall("failure")) + list(case.findall("error")):
            notice(case.attrib.get("name", str(report)), failure.text or failure.attrib.get("message", "Unknown failure"))
