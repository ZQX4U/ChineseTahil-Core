#!/usr/bin/env python3
"""Generator vektor uji JSON deterministik ChineseTahil.

Dijalankan ulang menghasilkan byte yang sama persis:
  python3 tests/generate_vectors.py > /tmp/vectors.json
Vektor mencakup r/s leading-zero (tetap 64 hex per komponen),
integer batas byte/int64/suplai, interpretasi signed byte Java,
dan nilai BigInt JS sampai suplai maksimum serta di atas 2^53.
"""
import json, sys

MAX_SUPPLY_LI = 1_000_000_000
INT64_MAX = 2**63 - 1

def component(value):
    return format(value, "064x")

def signed_byte(value):
    return value - 256 if value >= 128 else value

vectors = {
    "schema": "chinesetahil-test-vectors/1",
    "sig_components_leading_zero": [
        {"value": str(v), "hex64": component(v),
         "length": len(component(v))}
        for v in (0, 1, 0x7f, 0x80, 0xff, 0xffff, 2**248, 2**255 - 19)
    ],
    "integer_boundaries": [
        {"name": name, "decimal": str(v), "hex": hex(v)}
        for name, v in [
            ("zero", 0), ("byte_0x7f", 0x7f), ("byte_0x80", 0x80),
            ("byte_0xff", 0xff), ("uint16_max", 0xffff),
            ("supply_minus_1_li", MAX_SUPPLY_LI - 1),
            ("supply_li", MAX_SUPPLY_LI),
            ("supply_plus_1_li", MAX_SUPPLY_LI + 1),
            ("js_safe_integer_max", 2**53 - 1),
            ("js_2_pow_53", 2**53),
            ("js_2_pow_53_plus_1", 2**53 + 1),
            ("int64_max_minus_1", INT64_MAX - 1),
            ("int64_max", INT64_MAX),
        ]
    ],
    "java_signed_bytes": [
        {"unsigned": v, "signed": signed_byte(v),
         "hex": format(v, "02x")}
        for v in (0, 1, 0x7f, 0x80, 0x81, 0xfe, 0xff)
    ],
    "js_bigint": [
        {"name": name, "decimal": str(v),
         "safe_integer": abs(v) <= 2**53 - 1}
        for name, v in [
            ("supply_li", MAX_SUPPLY_LI),
            ("amount_plus_fee_at_supply", MAX_SUPPLY_LI),
            ("block_nonce_above_2_pow_53", 2**53 + 1),
            ("block_nonce_int64_max", INT64_MAX),
        ]
    ],
    "encoding_rejections": [
        {"field": "sig_r", "value": "0" * 63, "reason": "length 63"},
        {"field": "sig_r", "value": "0" * 65, "reason": "length 65"},
        {"field": "sig_s", "value": "A" * 64, "reason": "uppercase"},
        {"field": "pubkey", "value": "02" + "11" * 31,
         "reason": "length 64"},
        {"field": "pubkey", "value": "02" + "11" * 33,
         "reason": "length 68"},
        {"field": "pubkey", "value": "04" + "11" * 32,
         "reason": "uncompressed prefix"},
        {"field": "sig", "value": [], "reason": "empty array"},
        {"field": "txs", "value": [], "reason": "empty array"},
        {"field": "chain", "value": [], "reason": "empty array"},
    ],
}

if __name__ == "__main__":
    json.dump(vectors, sys.stdout, indent=2, sort_keys=True)
    sys.stdout.write("\n")
