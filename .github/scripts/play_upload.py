"""Upload a GoThere AAB to the Play production track, committed with
changesNotSentForReview=true (operator clicks Send changes for review in Play Console).

python play_upload.py <aab> <versionCode> <versionName> <release_notes.json> <service_account.json>
"""
import json
import sys

from google.auth.transport.requests import AuthorizedSession
from google.oauth2 import service_account

PKG = "com.gothere.app"
B = f"https://androidpublisher.googleapis.com/androidpublisher/v3/applications/{PKG}"
U = f"https://androidpublisher.googleapis.com/upload/androidpublisher/v3/applications/{PKG}"


def main(aab, vc, vn, notes_path, sa_path):
    notes_cfg = json.load(open(notes_path, encoding="utf-8"))
    if str(notes_cfg.get("versionCode")) != str(vc):
        sys.exit(f"release_notes.json is for versionCode {notes_cfg.get('versionCode')}, build is {vc}: update it first")
    notes = [{"language": k, "text": v} for k, v in notes_cfg["notes"].items()]
    creds = service_account.Credentials.from_service_account_file(
        sa_path, scopes=["https://www.googleapis.com/auth/androidpublisher"])
    s = AuthorizedSession(creds)
    edit = s.post(B + "/edits", json={}).json()["id"]
    try:
        for t in s.get(f"{B}/edits/{edit}/tracks").json().get("tracks", []):
            print(t["track"], [(r.get("name"), r.get("versionCodes"), r.get("status")) for r in t.get("releases", [])])
        with open(aab, "rb") as f:
            r = s.post(f"{U}/edits/{edit}/bundles?uploadType=media", data=f,
                       headers={"Content-Type": "application/octet-stream"}, timeout=900)
        print("upload", r.status_code, r.text[:300])
        if r.status_code != 200:
            sys.exit(1)
        if int(r.json()["versionCode"]) != int(vc):
            sys.exit("uploaded versionCode does not match")
        r = s.put(f"{B}/edits/{edit}/tracks/production", json={"track": "production", "releases": [
            {"name": vn, "versionCodes": [str(vc)], "status": "completed", "releaseNotes": notes}]})
        print("track", r.status_code, r.text[:300])
        if r.status_code != 200:
            sys.exit(1)
        r = s.post(f"{B}/edits/{edit}:commit?changesNotSentForReview=true")
        print("commit", r.status_code, r.text[:300])
        if r.status_code != 200:
            sys.exit(1)
        edit = None
        print(f"vc{vc} ({vn}) is on production as a draft. Send changes for review in Play Console.")
    finally:
        if edit:
            s.delete(f"{B}/edits/{edit}")


if __name__ == "__main__":
    if len(sys.argv) != 6:
        sys.exit(__doc__)
    main(*sys.argv[1:])
