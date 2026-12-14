"""Upload a GoThere AAB to the Play production track as a DRAFT release.
A draft is never reviewed or rolled out on its own: the operator opens it in Play Console
and starts the rollout (Review release > Start rollout), which sends it for review.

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
            {"name": vn, "versionCodes": [str(vc)], "status": "draft", "releaseNotes": notes}]})
        print("track", r.status_code, r.text[:300])
        if r.status_code != 200:
            sys.exit(1)
        # When other changes are pending, Play wants changesNotSentForReview=true; when nothing
        # is pending it rejects that flag. The release is a draft either way, so it is never
        # sent for review by this commit.
        r = s.post(f"{B}/edits/{edit}:commit?changesNotSentForReview=true")
        if r.status_code == 400 and "sent for review automatically" in r.text:
            r = s.post(f"{B}/edits/{edit}:commit")
        print("commit", r.status_code, r.text[:300])
        if r.status_code != 200:
            sys.exit(1)
        edit = None
        print(f"vc{vc} ({vn}) is a DRAFT release on production. Start the rollout in Play Console.")
    finally:
        if edit:
            s.delete(f"{B}/edits/{edit}")


if __name__ == "__main__":
    if len(sys.argv) != 6:
        sys.exit(__doc__)
    main(*sys.argv[1:])
