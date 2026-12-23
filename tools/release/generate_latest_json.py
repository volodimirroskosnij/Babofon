#!/usr/bin/env python3
import argparse
import json
import os
import sys


def main() -> int:
    parser = argparse.ArgumentParser(description="Generate static releases/latest.json for Babofon updates.")
    parser.add_argument("--repo", required=True, help="GitHub repository slug (owner/repo)")
    parser.add_argument("--tag", required=True, help="Release tag (e.g. v0.5.0)")
    parser.add_argument("--apk", required=True, help="Path to built release APK")
    parser.add_argument("--sha256", required=True, help="Path to APK .sha256 file")
    parser.add_argument("--notes", default="", help="Optional path to release notes markdown file")
    parser.add_argument("--body", default="", help="Optional fallback release notes string")
    parser.add_argument("--out", required=True, help="Output path for latest.json")
    args = parser.parse_args()

    if not os.path.isfile(args.apk):
        print(f"APK file not found: {args.apk}", file=sys.stderr)
        return 1
    if not os.path.isfile(args.sha256):
        print(f"SHA-256 file not found: {args.sha256}", file=sys.stderr)
        return 1

    body = args.body.strip()
    if args.notes and os.path.isfile(args.notes):
        with open(args.notes, "r", encoding="utf-8") as f:
            file_body = f.read().strip()
            if file_body:
                body = file_body

    apk_name = os.path.basename(args.apk)
    sha_name = os.path.basename(args.sha256)
    base_url = f"https://github.com/{args.repo}/releases/download/{args.tag}"

    payload = {
        "tag_name": args.tag,
        "body": body,
        "assets": [
            {
                "name": apk_name,
                "size": os.path.getsize(args.apk),
                "browser_download_url": f"{base_url}/{apk_name}",
            },
            {
                "name": sha_name,
                "size": os.path.getsize(args.sha256),
                "browser_download_url": f"{base_url}/{sha_name}",
            },
        ],
    }

    out_dir = os.path.dirname(os.path.abspath(args.out))
    if out_dir:
        os.makedirs(out_dir, exist_ok=True)
    with open(args.out, "w", encoding="utf-8") as f:
        json.dump(payload, f, ensure_ascii=False, indent=2)
        f.write("\n")

    print(f"Generated {args.out} for {args.tag} ({apk_name}: {payload['assets'][0]['size']} bytes)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
