"""Validate resolved production Compose JSON, without printing credentials."""
import json
import re
import sys
from urllib.parse import urlsplit

SERVICES = ("postgres", "identity-service", "catalog-service", "assessment-service",
            "learning-service", "subscription-service", "knowledge-service",
            "content-service", "gateway", "web")

def validate(config, sha):
    errors = []
    services = config.get("services", {})
    if not re.fullmatch(r"[0-9a-f]{40}", sha):
        errors.append("RELEASE_SHA must be a full 40-character lowercase Git commit SHA")
    if set(services) != set(SERVICES):
        errors.append("Production must contain exactly the ten expected services")
    for name in SERVICES:
        svc = services.get(name, {})
        env = svc.get("environment", {})
        if not svc.get("image", "").endswith(f":{name}-{sha}"):
            errors.append(f"{name}: incorrect release image")
        if svc.get("build"):
            errors.append(f"{name}: local build is forbidden in production")
        if name != "web" and svc.get("ports"):
            errors.append(f"{name}: unexpected host ports")
        if name not in ("postgres", "web"):
            if env.get("SPRING_PROFILES_ACTIVE") != "prod" or env.get("SWAGGER_UI_ENABLED") != "false":
                errors.append(f"{name}: unsafe production profile or Swagger setting")
        for key, value in env.items():
            if ("PASSWORD" in key or "CLIENT_SECRET" in key) and value:
                if str(value).startswith("change-me-"):
                    errors.append(f"{name}: placeholder {key}")
    identity = services.get("identity-service", {}).get("environment", {})
    billing = services.get("subscription-service", {}).get("environment", {})
    web = services.get("web", {}).get("environment", {})
    url = urlsplit(identity.get("PUBLIC_BASE_URL", ""))
    domains = {v.strip().lower() for v in web.get("SITE_ADDRESS", "").split(",")}
    if (url.scheme != "https" or not url.hostname or url.hostname.lower() not in domains
            or url.username or url.password or url.path not in ("", "/") or url.query or url.fragment
            or billing.get("PUBLIC_BASE_URL") != identity.get("PUBLIC_BASE_URL")):
        errors.append("PUBLIC_BASE_URL must be HTTPS, match SITE_ADDRESS, and agree across services")
    if billing.get("PAYMENTS_ALLOW_SANDBOX_IN_PROD") != "false":
        errors.append("Production payment sandbox override must be disabled")
    if billing.get("PAYMENT_PROVIDER", "").upper() == "PAYHERE":
        if billing.get("PAYHERE_SANDBOX") != "false" or not all(
            billing.get(k) for k in ("PAYHERE_MERCHANT_ID", "PAYHERE_MERCHANT_SECRET")
        ):
            errors.append("Live PayHere needs credentials and sandbox=false")
    elif billing.get("PAYMENT_PROVIDER", "").upper() not in ("NONE", "TEST"):
        errors.append("Unsupported payment provider")
    return errors

if __name__ == "__main__":
    issues = validate(json.load(sys.stdin), sys.argv[1])
    if issues:
        for issue in issues:
            print("ERROR:", issue, file=sys.stderr)
        sys.exit(1)
    print("Production Compose policy passed.")
