
#!/usr/bin/env python3
"""
Fails when a version pinned in backend/pom.xml is older than the version
managed by Spring Boot, meaning the pin has become a downgrade and should
be removed.
"""

import re
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

POM_PATH = Path("backend/pom.xml")
MAX_RETRIES = 5
TIMEOUT = 30

RETRYABLE_HTTP_CODES = {429, 500, 502, 503, 504}


# ---------------------------------------------------------
# Read Maven POM
# ---------------------------------------------------------

if not POM_PATH.exists():
    sys.exit(f"ERROR: {POM_PATH} not found")

pom = POM_PATH.read_text(encoding="utf-8")

boot = re.search(
    r"<artifactId>spring-boot-starter-parent</artifactId>\s*"
    r"<version>([^<]+)</version>",
    pom,
)

if not boot:
    sys.exit("ERROR: Couldn't find Spring Boot version in backend/pom.xml")

boot_version = boot.group(1).strip()

pins = dict(
    re.findall(
        r"<([a-z0-9.-]+\.version)>([^<]+)</\1>",
        pom,
    )
)

if not pins:
    print("No explicit dependency version pins found.")
    sys.exit(0)


# ---------------------------------------------------------
# Maven Central URL
# ---------------------------------------------------------

url = (
    "https://repo.maven.apache.org/maven2/"
    "org/springframework/boot/spring-boot-dependencies/"
    f"{boot_version}/"
    f"spring-boot-dependencies-{boot_version}.pom"
)


# ---------------------------------------------------------
# HTTP Fetch with retry and exponential backoff
# ---------------------------------------------------------

def fetch(address, tries=MAX_RETRIES):
    """Fetch Maven metadata with retry handling for transient failures."""

    for attempt in range(1, tries + 1):

        request = urllib.request.Request(
            address,
            headers={
                "User-Agent": "exam-platform-pin-check/1.0",
                "Accept": "application/xml",
            },
        )

        try:
            with urllib.request.urlopen(
                request,
                timeout=TIMEOUT,
            ) as response:
                return response.read().decode("utf-8")

        except urllib.error.HTTPError as error:

            if error.code not in RETRYABLE_HTTP_CODES:
                raise

            if attempt == tries:
                raise

            retry_after = error.headers.get("Retry-After")

            try:
                delay = (
                    int(retry_after)
                    if retry_after
                    else min(2 ** attempt, 60)
                )
            except ValueError:
                delay = min(2 ** attempt, 60)

            print(
                f"HTTP {error.code} from Maven Central. "
                f"Attempt {attempt}/{tries}. "
                f"Retrying in {delay}s..."
            )

        except urllib.error.URLError as error:

            if attempt == tries:
                raise

            delay = min(2 ** attempt, 60)

            print(
                f"Network error: {error}. "
                f"Attempt {attempt}/{tries}. "
                f"Retrying in {delay}s..."
            )

        time.sleep(delay)

    raise RuntimeError("Maven Central request failed after retries")


# ---------------------------------------------------------
# Fetch Spring Boot dependency management
# ---------------------------------------------------------

try:
    managed_pom = fetch(url)

except Exception as error:
    sys.exit(
        f"ERROR: Failed to fetch Spring Boot dependency management "
        f"for version {boot_version}: {error}"
    )


managed = dict(
    re.findall(
        r"<([a-z0-9.-]+\.version)>([^<$]+)</\1>",
        managed_pom,
    )
)


# ---------------------------------------------------------
# Version comparison
# ---------------------------------------------------------

def version_key(version):
    """
    Compare numeric and textual version components.

    Example:
    1.2.10 > 1.2.9
    """

    parts = re.split(r"[.-]", version.strip())

    return [
        (0, int(part)) if part.isdigit()
        else (1, part.lower())
        for part in parts
    ]


# ---------------------------------------------------------
# Check explicit pins against Spring Boot managed versions
# ---------------------------------------------------------

failed = False

print(f"Spring Boot version: {boot_version}")
print("Checking explicit dependency pins...\n")

for name, ours in sorted(pins.items()):

    ours = ours.strip()
    theirs = managed.get(name)

    if theirs is None:
        print(
            f"{name}: pinned {ours}; "
            "not managed by this Spring Boot BOM (skipped)"
        )
        continue

    theirs = theirs.strip()

    if version_key(ours) < version_key(theirs):

        print(
            f"::error file=backend/pom.xml::"
            f"{name} is pinned to {ours}, but Spring Boot "
            f"{boot_version} manages {theirs}. "
            f"The pin is now a downgrade; remove it."
        )

        failed = True

    else:

        print(
            f"{name}: pinned {ours}, "
            f"Spring Boot manages {theirs} (ok)"
        )


# ---------------------------------------------------------
# Final result
# ---------------------------------------------------------

if failed:
    print(
        "\nDependency pin check FAILED. "
        "Remove outdated pins from backend/pom.xml."
    )
    sys.exit(1)

print("\nDependency pin check PASSED.")
sys.exit(0)
