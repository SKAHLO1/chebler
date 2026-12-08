"""Independent reference implementation of the Chebler canonical encoding.

Writes spec/golden/terms_v1.json and spec/golden/evidence_policy_v1.json.
Rust (tests/program-tests), TypeScript (functions) and Kotlin (android) all
assert their encoders reproduce these bytes. Run: python -I spec/golden/generate.py
"""
import hashlib
import json
import os
import struct

ALPHABET = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"


def b58decode(s: str) -> bytes:
    n = 0
    for ch in s:
        n = n * 58 + ALPHABET.index(ch)
    raw = n.to_bytes((n.bit_length() + 7) // 8, "big") if n else b""
    pad = len(s) - len(s.lstrip("1"))
    out = b"\x00" * pad + raw
    assert len(out) == 32, s
    return out


def b58encode(b: bytes) -> str:
    n = int.from_bytes(b, "big")
    out = ""
    while n:
        n, r = divmod(n, 58)
        out = ALPHABET[r] + out
    return "1" * (len(b) - len(b.lstrip(b"\x00"))) + out


def key(seed: str) -> str:
    return b58encode(hashlib.sha256(seed.encode()).digest())


def evidence_policy(retention_days, max_bytes, mimes, brief_digest_hex):
    v = b"CHEBLER_EVIDENCE_POLICY_V1"
    v += struct.pack("<IQH", retention_days, max_bytes, len(mimes))
    for m in mimes:
        mb = m.encode("utf-8")
        v += struct.pack("<H", len(mb)) + mb
    v += bytes.fromhex(brief_digest_hex)
    return v


def terms(i):
    v = b"CHEBLER_TERMS_V1" + struct.pack("<H", 1)
    v += b58decode(i["programId"])
    v += bytes.fromhex(i["offerId"])
    for k in ["sponsor", "contributor", "reviewer", "projectMint", "stableMint"]:
        v += b58decode(i[k])
    v += struct.pack("<QQQ", int(i["projectAmount"]), int(i["stableAmount"]), int(i["fallbackStableAmount"]))
    v += struct.pack(
        "<qqqq",
        int(i["acceptDeadline"]), int(i["deliverDeadline"]), int(i["reviewDuration"]), int(i["disputeDuration"]),
    )
    v += bytes.fromhex(i["evidencePolicyHash"])
    assert len(v) == 314
    return v


here = os.path.dirname(os.path.abspath(__file__))

policies = [
    {"name": "default-pdf-zip", "retentionDays": 180, "maxBytes": "26214400",
     "mimeTypes": ["application/pdf", "application/zip", "image/png"], "briefDigest": "00" * 32},
    {"name": "unicode-mime-and-brief", "retentionDays": 30, "maxBytes": "1048576",
     "mimeTypes": ["text/plain; charset=utf-8", "image/svg+xml"],
     "briefDigest": hashlib.sha256("Brief: identité visuelle ✓".encode()).hexdigest()},
]
pol_out = []
for p in policies:
    pre = evidence_policy(p["retentionDays"], int(p["maxBytes"]), p["mimeTypes"], p["briefDigest"])
    pol_out.append({"name": p["name"], "input": {k: v for k, v in p.items() if k != "name"},
                    "preimageHex": pre.hex(), "hash": hashlib.sha256(pre).hexdigest()})

base = {
    "programId": "9hUrw1U3HuC4RsT41CpyL6uzTxx3BcJepwQtCEeX3RAY",
    "offerId": "00112233445566778899aabbccddeeff",
    "sponsor": key("sponsor"), "contributor": key("contributor"), "reviewer": key("reviewer"),
    "projectMint": key("project-mint"), "stableMint": key("stable-mint"),
    "projectAmount": "10000000000", "stableAmount": "600000000", "fallbackStableAmount": "250000000",
    "acceptDeadline": "1800003600", "deliverDeadline": "1800604800",
    "reviewDuration": "600", "disputeDuration": "900",
    "evidencePolicyHash": pol_out[0]["hash"],
}
edge = dict(base, offerId="ff" * 16, projectAmount=str(2**64 - 1), stableAmount="1",
            fallbackStableAmount="0", acceptDeadline="-1", deliverDeadline=str(2**63 - 1),
            reviewDuration="60", disputeDuration=str(30 * 86400), evidencePolicyHash=pol_out[1]["hash"])
cases = []
for name, i in [("illustrative-identity-milestone", base), ("integer-edges", edge)]:
    pre = terms(i)
    cases.append({"name": name, "input": i, "preimageHex": pre.hex(), "termsHash": hashlib.sha256(pre).hexdigest()})

with open(os.path.join(here, "terms_v1.json"), "w", newline="\n") as f:
    json.dump({"schema": "chebler.terms.v1", "cases": cases}, f, indent=2)
    f.write("\n")
with open(os.path.join(here, "evidence_policy_v1.json"), "w", newline="\n") as f:
    json.dump({"schema": "chebler.evidence_policy.v1", "cases": pol_out}, f, indent=2, ensure_ascii=False)
    f.write("\n")
print("wrote", len(cases), "terms cases,", len(pol_out), "policy cases")
