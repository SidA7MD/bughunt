"""Signs a fresh fictitious learner in on the staging stack and prints the access token (ZAP API scan, deploy/README.md).

Standard library only: it runs inside the ZAP image. The address is new on every run, so no quota is spent twice.
"""

import json
import sys
import time
import urllib.request
import uuid

base = sys.argv[1] if len(sys.argv) > 1 else "http://web"
body = json.dumps({
    "email": f"zap-{int(time.time())}@example.test",
    "device": {"installationId": str(uuid.uuid4()), "platform": "WEB", "appVersion": "1.0.0"},
}).encode()
request = urllib.request.Request(f"{base}/v1/auth/sign-ins", data=body, method="POST", headers={
    "Content-Type": "application/json",
    "X-App-Platform": "WEB",
    "X-App-Version": "1.0.0",
})
with urllib.request.urlopen(request, timeout=30) as response:
    print(json.load(response)["accessToken"])
