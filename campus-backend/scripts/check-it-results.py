"""Reject missing, empty, skipped, or failed required Surefire suites."""
import sys
from pathlib import Path
from xml.etree import ElementTree


def main(required):
    if not required:
        raise SystemExit("Pass the required Surefire suite names.")
    reports = {}
    for report in sorted(Path.cwd().glob("*/target/surefire-reports/TEST-*.xml")):
        suite_name = report.stem.removeprefix("TEST-").rsplit(".", 1)[-1]
        if suite_name in required:
            reports.setdefault(suite_name, []).append(report)

    failed = False
    for name in required:
        paths = reports.get(name, [])
        if len(paths) != 1:
            print(f"FAIL {name}: expected one report, found {len(paths)}")
            failed = True
            continue

        suite = ElementTree.parse(paths[0]).getroot()
        tests, skipped, errors, failures = (
            int(suite.attrib[key]) for key in ("tests", "skipped", "errors", "failures")
        )
        passed = tests > 0 and skipped == errors == failures == 0
        status = "PASS" if passed else "FAIL"
        print(f"{status} {name}: tests={tests} skipped={skipped} errors={errors} failures={failures}")
        failed |= not passed
    return int(failed)


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
