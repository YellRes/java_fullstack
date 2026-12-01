#!/usr/bin/env python3
"""Issue a one-time activation code for a verified legacy account owner."""

import argparse
import hashlib
from pathlib import Path
import secrets
import subprocess
import sys


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("username")
    username = parser.parse_args().username
    if not username or len(username) > 60:
        parser.error("用户名应为 1 到 60 个字符")

    code = secrets.token_urlsafe(32)
    digest = hashlib.sha256(code.encode("ascii")).hexdigest()
    # Hex-encode the name before passing it to SQL, including names with quotes.
    name_hex = username.encode("utf-8").hex()
    sql = f"""
        INSERT INTO scout_account_activation (account_id, token_hash, expires_at)
        SELECT id, '{digest}', CURRENT_TIMESTAMP + INTERVAL 24 HOUR
        FROM scout_account
        WHERE display_name = CONVERT(0x{name_hex} USING utf8mb4) AND password_hash IS NULL
        ON DUPLICATE KEY UPDATE
          token_hash = '{digest}', expires_at = CURRENT_TIMESTAMP + INTERVAL 24 HOUR;
        SELECT ROW_COUNT();
        """
    result = subprocess.run(
        [
            "docker", "compose", "exec", "-T", "mysql", "sh", "-c",
            'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql --batch --skip-column-names '
            '--default-character-set=utf8mb4 -u "$MYSQL_USER" "$MYSQL_DATABASE"',
        ],
        cwd=Path(__file__).resolve().parents[1],
        input=sql,
        capture_output=True,
        text=True,
    )
    if result.returncode != 0:
        print(result.stderr.strip(), file=sys.stderr)
        return result.returncode
    if result.stdout.strip() not in {"1", "2"}:
        print("用户名不存在或已设置密码。", file=sys.stderr)
        return 1

    print("请私下将以下一次性激活码交给已确认身份的账号所有者。24 小时内有效。")
    print(code)
    return 0


if __name__ == "__main__":
    sys.exit(main())
