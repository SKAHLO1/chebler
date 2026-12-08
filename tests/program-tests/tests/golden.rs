//! Shared golden vectors for the canonical terms encoding (spec/canonical-encoding.md).
use anchor_lang::prelude::Pubkey;
use chebler::state::TermsInput;
use std::str::FromStr;

fn b32(s: &str) -> [u8; 32] {
    hex::decode(s).unwrap().try_into().unwrap()
}

#[test]
fn terms_hash_matches_golden_vectors() {
    let path = concat!(env!("CARGO_MANIFEST_DIR"), "/../../spec/golden/terms_v1.json");
    let v: serde_json::Value = serde_json::from_str(&std::fs::read_to_string(path).unwrap()).unwrap();
    let cases = v["cases"].as_array().unwrap();
    assert!(!cases.is_empty());
    for c in cases {
        let i = &c["input"];
        let pk = |k: &str| Pubkey::from_str(i[k].as_str().unwrap()).unwrap();
        let num = |k: &str| i[k].as_str().unwrap().parse::<u64>().unwrap();
        let int = |k: &str| i[k].as_str().unwrap().parse::<i64>().unwrap();
        let t = TermsInput {
            offer_id: hex::decode(i["offerId"].as_str().unwrap()).unwrap().try_into().unwrap(),
            contributor: pk("contributor"),
            reviewer: pk("reviewer"),
            project_mint: pk("projectMint"),
            stable_mint: pk("stableMint"),
            project_amount: num("projectAmount"),
            stable_amount: num("stableAmount"),
            fallback_stable_amount: num("fallbackStableAmount"),
            accept_deadline: int("acceptDeadline"),
            deliver_deadline: int("deliverDeadline"),
            review_duration: int("reviewDuration"),
            dispute_duration: int("disputeDuration"),
            evidence_policy_hash: b32(i["evidencePolicyHash"].as_str().unwrap()),
        };
        let program = pk("programId");
        let pre = chebler::terms::terms_preimage(&program, &pk("sponsor"), &t);
        assert_eq!(pre.len(), 314);
        assert_eq!(hex::encode(&pre), c["preimageHex"].as_str().unwrap(), "{}", c["name"]);
        let h = chebler::terms::terms_hash(&program, &pk("sponsor"), &t);
        assert_eq!(hex::encode(h), c["termsHash"].as_str().unwrap(), "{}", c["name"]);
    }
}
