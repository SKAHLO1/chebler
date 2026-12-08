/**
 * Program IDL in camelCase format in order to be used in JS/TS.
 *
 * Note that this is only a type helper and is not the actual IDL. The original
 * IDL can be found at `target/idl/chebler.json`.
 */
export type Chebler = {
  "address": "9hUrw1U3HuC4RsT41CpyL6uzTxx3BcJepwQtCEeX3RAY",
  "metadata": {
    "name": "chebler",
    "version": "0.1.0",
    "spec": "0.1.0",
    "description": "Chebler milestone escrow: two funded payout options, named reviewer, fallback"
  },
  "instructions": [
    {
      "name": "accept",
      "docs": [
        "Contributor accepts the pinned terms version before acceptance expiry."
      ],
      "discriminator": [
        65,
        150,
        70,
        216,
        133,
        6,
        107,
        4
      ],
      "accounts": [
        {
          "name": "agreement",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "const",
                "value": [
                  99,
                  104,
                  101,
                  98,
                  108,
                  101,
                  114,
                  45,
                  97,
                  103,
                  114,
                  101,
                  101,
                  109,
                  101,
                  110,
                  116,
                  45,
                  118,
                  49
                ]
              },
              {
                "kind": "account",
                "path": "agreement.sponsor",
                "account": "agreement"
              },
              {
                "kind": "account",
                "path": "agreement.offerId",
                "account": "agreement"
              }
            ]
          }
        },
        {
          "name": "actor",
          "signer": true
        }
      ],
      "args": [
        {
          "name": "termsHash",
          "type": {
            "array": [
              "u8",
              32
            ]
          }
        }
      ]
    },
    {
      "name": "addMint",
      "docs": [
        "Allowlist a standard SPL test mint (classic Token program, no freeze authority)."
      ],
      "discriminator": [
        171,
        222,
        111,
        37,
        60,
        166,
        208,
        108
      ],
      "accounts": [
        {
          "name": "admin",
          "signer": true,
          "relations": [
            "config"
          ]
        },
        {
          "name": "config",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "const",
                "value": [
                  99,
                  104,
                  101,
                  98,
                  108,
                  101,
                  114,
                  45,
                  99,
                  111,
                  110,
                  102,
                  105,
                  103,
                  45,
                  118,
                  49
                ]
              },
              {
                "kind": "account",
                "path": "admin"
              }
            ]
          }
        },
        {
          "name": "mint"
        }
      ],
      "args": [
        {
          "name": "stable",
          "type": "bool"
        }
      ]
    },
    {
      "name": "approve",
      "docs": [
        "Sponsor approves delivery before review due."
      ],
      "discriminator": [
        69,
        74,
        217,
        36,
        115,
        117,
        97,
        76
      ],
      "accounts": [
        {
          "name": "agreement",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "const",
                "value": [
                  99,
                  104,
                  101,
                  98,
                  108,
                  101,
                  114,
                  45,
                  97,
                  103,
                  114,
                  101,
                  101,
                  109,
                  101,
                  110,
                  116,
                  45,
                  118,
                  49
                ]
              },
              {
                "kind": "account",
                "path": "agreement.sponsor",
                "account": "agreement"
              },
              {
                "kind": "account",
                "path": "agreement.offerId",
                "account": "agreement"
              }
            ]
          }
        },
        {
          "name": "actor",
          "signer": true
        }
      ],
      "args": []
    },
    {
      "name": "approveCancel",
      "docs": [
        "Sponsor or contributor records a revocable approval bound to the current",
        "state nonce. When both approvals match the current nonce in a cancellable",
        "state, both reserves are refunded in the same transaction."
      ],
      "discriminator": [
        51,
        132,
        152,
        94,
        73,
        43,
        253,
        232
      ],
      "accounts": [
        {
          "name": "agreement",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "const",
                "value": [
                  99,
                  104,
                  101,
                  98,
                  108,
                  101,
                  114,
                  45,
                  97,
                  103,
                  114,
                  101,
                  101,
                  109,
                  101,
                  110,
                  116,
                  45,
                  118,
                  49
                ]
              },
              {
                "kind": "account",
                "path": "agreement.sponsor",
                "account": "agreement"
              },
              {
                "kind": "account",
                "path": "agreement.offerId",
                "account": "agreement"
              }
            ]
          }
        },
        {
          "name": "authority",
          "docs": [
            "Acting party (checked per instruction); any signer for permissionless timeouts."
          ],
          "signer": true
        },
        {
          "name": "payer",
          "docs": [
            "Explicit fee/rent payer for any destination account that must be created."
          ],
          "writable": true,
          "signer": true
        },
        {
          "name": "sponsor",
          "writable": true
        },
        {
          "name": "contributor"
        },
        {
          "name": "projectMint"
        },
        {
          "name": "stableMint"
        },
        {
          "name": "projectVault",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "account",
                "path": "agreement"
              },
              {
                "kind": "account",
                "path": "tokenProgram"
              },
              {
                "kind": "account",
                "path": "projectMint"
              }
            ],
            "program": {
              "kind": "const",
              "value": [
                140,
                151,
                37,
                143,
                78,
                36,
                137,
                241,
                187,
                61,
                16,
                41,
                20,
                142,
                13,
                131,
                11,
                90,
                19,
                153,
                218,
                255,
                16,
                132,
                4,
                142,
                123,
                216,
                219,
                233,
                248,
                89
              ]
            }
          }
        },
        {
          "name": "stableVault",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "account",
                "path": "agreement"
              },
              {
                "kind": "account",
                "path": "tokenProgram"
              },
              {
                "kind": "account",
                "path": "stableMint"
              }
            ],
            "program": {
              "kind": "const",
              "value": [
                140,
                151,
                37,
                143,
                78,
                36,
                137,
                241,
                187,
                61,
                16,
                41,
                20,
                142,
                13,
                131,
                11,
                90,
                19,
                153,
                218,
                255,
                16,
                132,
                4,
                142,
                123,
                216,
                219,
                233,
                248,
                89
              ]
            }
          }
        },
        {
          "name": "contributorProjectAta",
          "writable": true
        },
        {
          "name": "contributorStableAta",
          "writable": true
        },
        {
          "name": "sponsorProjectAta",
          "writable": true
        },
        {
          "name": "sponsorStableAta",
          "writable": true
        },
        {
          "name": "tokenProgram",
          "address": "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
        },
        {
          "name": "associatedTokenProgram",
          "address": "ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL"
        },
        {
          "name": "systemProgram",
          "address": "11111111111111111111111111111111"
        }
      ],
      "args": [
        {
          "name": "expectedStateNonce",
          "type": "u32"
        }
      ]
    },
    {
      "name": "claim",
      "docs": [
        "Contributor exercises exactly one payout. Allowed after approval, a",
        "contributor ruling, or silently once `now >= review_due` (derived from",
        "chain time, no separate transition required). Earned claims never expire."
      ],
      "discriminator": [
        62,
        198,
        214,
        193,
        213,
        159,
        108,
        210
      ],
      "accounts": [
        {
          "name": "agreement",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "const",
                "value": [
                  99,
                  104,
                  101,
                  98,
                  108,
                  101,
                  114,
                  45,
                  97,
                  103,
                  114,
                  101,
                  101,
                  109,
                  101,
                  110,
                  116,
                  45,
                  118,
                  49
                ]
              },
              {
                "kind": "account",
                "path": "agreement.sponsor",
                "account": "agreement"
              },
              {
                "kind": "account",
                "path": "agreement.offerId",
                "account": "agreement"
              }
            ]
          }
        },
        {
          "name": "authority",
          "docs": [
            "Acting party (checked per instruction); any signer for permissionless timeouts."
          ],
          "signer": true
        },
        {
          "name": "payer",
          "docs": [
            "Explicit fee/rent payer for any destination account that must be created."
          ],
          "writable": true,
          "signer": true
        },
        {
          "name": "sponsor",
          "writable": true
        },
        {
          "name": "contributor"
        },
        {
          "name": "projectMint"
        },
        {
          "name": "stableMint"
        },
        {
          "name": "projectVault",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "account",
                "path": "agreement"
              },
              {
                "kind": "account",
                "path": "tokenProgram"
              },
              {
                "kind": "account",
                "path": "projectMint"
              }
            ],
            "program": {
              "kind": "const",
              "value": [
                140,
                151,
                37,
                143,
                78,
                36,
                137,
                241,
                187,
                61,
                16,
                41,
                20,
                142,
                13,
                131,
                11,
                90,
                19,
                153,
                218,
                255,
                16,
                132,
                4,
                142,
                123,
                216,
                219,
                233,
                248,
                89
              ]
            }
          }
        },
        {
          "name": "stableVault",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "account",
                "path": "agreement"
              },
              {
                "kind": "account",
                "path": "tokenProgram"
              },
              {
                "kind": "account",
                "path": "stableMint"
              }
            ],
            "program": {
              "kind": "const",
              "value": [
                140,
                151,
                37,
                143,
                78,
                36,
                137,
                241,
                187,
                61,
                16,
                41,
                20,
                142,
                13,
                131,
                11,
                90,
                19,
                153,
                218,
                255,
                16,
                132,
                4,
                142,
                123,
                216,
                219,
                233,
                248,
                89
              ]
            }
          }
        },
        {
          "name": "contributorProjectAta",
          "writable": true
        },
        {
          "name": "contributorStableAta",
          "writable": true
        },
        {
          "name": "sponsorProjectAta",
          "writable": true
        },
        {
          "name": "sponsorStableAta",
          "writable": true
        },
        {
          "name": "tokenProgram",
          "address": "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
        },
        {
          "name": "associatedTokenProgram",
          "address": "ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL"
        },
        {
          "name": "systemProgram",
          "address": "11111111111111111111111111111111"
        }
      ],
      "args": [
        {
          "name": "choice",
          "type": {
            "defined": {
              "name": "payoutChoice"
            }
          }
        }
      ]
    },
    {
      "name": "consentReview",
      "docs": [
        "Named reviewer consents to an exact terms hash for (sponsor, offer_id)."
      ],
      "discriminator": [
        27,
        46,
        238,
        182,
        7,
        165,
        27,
        77
      ],
      "accounts": [
        {
          "name": "reviewer",
          "writable": true,
          "signer": true
        },
        {
          "name": "consent",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "const",
                "value": [
                  99,
                  104,
                  101,
                  98,
                  108,
                  101,
                  114,
                  45,
                  99,
                  111,
                  110,
                  115,
                  101,
                  110,
                  116,
                  45,
                  118,
                  49
                ]
              },
              {
                "kind": "arg",
                "path": "sponsor"
              },
              {
                "kind": "arg",
                "path": "offerId"
              },
              {
                "kind": "account",
                "path": "reviewer"
              }
            ]
          }
        },
        {
          "name": "systemProgram",
          "address": "11111111111111111111111111111111"
        }
      ],
      "args": [
        {
          "name": "sponsor",
          "type": "pubkey"
        },
        {
          "name": "offerId",
          "type": {
            "array": [
              "u8",
              16
            ]
          }
        },
        {
          "name": "termsHash",
          "type": {
            "array": [
              "u8",
              32
            ]
          }
        },
        {
          "name": "expiresAt",
          "type": "i64"
        }
      ]
    },
    {
      "name": "createAndFund",
      "docs": [
        "Atomically create the agreement and deposit BOTH full reserves."
      ],
      "discriminator": [
        81,
        241,
        83,
        179,
        19,
        203,
        167,
        64
      ],
      "accounts": [
        {
          "name": "sponsor",
          "docs": [
            "Sponsor signs, pays rent for the agreement and vaults, and funds both reserves."
          ],
          "writable": true,
          "signer": true
        },
        {
          "name": "config",
          "pda": {
            "seeds": [
              {
                "kind": "const",
                "value": [
                  99,
                  104,
                  101,
                  98,
                  108,
                  101,
                  114,
                  45,
                  99,
                  111,
                  110,
                  102,
                  105,
                  103,
                  45,
                  118,
                  49
                ]
              },
              {
                "kind": "account",
                "path": "config.admin",
                "account": "config"
              }
            ]
          }
        },
        {
          "name": "agreement",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "const",
                "value": [
                  99,
                  104,
                  101,
                  98,
                  108,
                  101,
                  114,
                  45,
                  97,
                  103,
                  114,
                  101,
                  101,
                  109,
                  101,
                  110,
                  116,
                  45,
                  118,
                  49
                ]
              },
              {
                "kind": "account",
                "path": "sponsor"
              },
              {
                "kind": "arg",
                "path": "terms.offerId"
              }
            ]
          }
        },
        {
          "name": "consent",
          "docs": [
            "Consumed: closed with rent returned to the reviewer who paid for it."
          ],
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "const",
                "value": [
                  99,
                  104,
                  101,
                  98,
                  108,
                  101,
                  114,
                  45,
                  99,
                  111,
                  110,
                  115,
                  101,
                  110,
                  116,
                  45,
                  118,
                  49
                ]
              },
              {
                "kind": "account",
                "path": "sponsor"
              },
              {
                "kind": "arg",
                "path": "terms.offerId"
              },
              {
                "kind": "arg",
                "path": "terms.reviewer"
              }
            ]
          }
        },
        {
          "name": "reviewer",
          "writable": true
        },
        {
          "name": "projectMint"
        },
        {
          "name": "stableMint"
        },
        {
          "name": "projectVault",
          "docs": [
            "Program-PDA-owned associated vaults. `init_if_needed` so a third party",
            "pre-creating a vault cannot block funding; any pre-existing balance is",
            "surplus, returned to the sponsor at settlement."
          ],
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "account",
                "path": "agreement"
              },
              {
                "kind": "account",
                "path": "tokenProgram"
              },
              {
                "kind": "account",
                "path": "projectMint"
              }
            ],
            "program": {
              "kind": "const",
              "value": [
                140,
                151,
                37,
                143,
                78,
                36,
                137,
                241,
                187,
                61,
                16,
                41,
                20,
                142,
                13,
                131,
                11,
                90,
                19,
                153,
                218,
                255,
                16,
                132,
                4,
                142,
                123,
                216,
                219,
                233,
                248,
                89
              ]
            }
          }
        },
        {
          "name": "stableVault",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "account",
                "path": "agreement"
              },
              {
                "kind": "account",
                "path": "tokenProgram"
              },
              {
                "kind": "account",
                "path": "stableMint"
              }
            ],
            "program": {
              "kind": "const",
              "value": [
                140,
                151,
                37,
                143,
                78,
                36,
                137,
                241,
                187,
                61,
                16,
                41,
                20,
                142,
                13,
                131,
                11,
                90,
                19,
                153,
                218,
                255,
                16,
                132,
                4,
                142,
                123,
                216,
                219,
                233,
                248,
                89
              ]
            }
          }
        },
        {
          "name": "sponsorProjectSource",
          "writable": true
        },
        {
          "name": "sponsorStableSource",
          "writable": true
        },
        {
          "name": "tokenProgram",
          "address": "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
        },
        {
          "name": "associatedTokenProgram",
          "address": "ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL"
        },
        {
          "name": "systemProgram",
          "address": "11111111111111111111111111111111"
        }
      ],
      "args": [
        {
          "name": "terms",
          "type": {
            "defined": {
              "name": "termsInput"
            }
          }
        }
      ]
    },
    {
      "name": "executeFallback",
      "docs": [
        "Anyone: execute the immutable fallback after the reviewer missed dispute due."
      ],
      "discriminator": [
        145,
        125,
        174,
        224,
        96,
        60,
        184,
        199
      ],
      "accounts": [
        {
          "name": "agreement",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "const",
                "value": [
                  99,
                  104,
                  101,
                  98,
                  108,
                  101,
                  114,
                  45,
                  97,
                  103,
                  114,
                  101,
                  101,
                  109,
                  101,
                  110,
                  116,
                  45,
                  118,
                  49
                ]
              },
              {
                "kind": "account",
                "path": "agreement.sponsor",
                "account": "agreement"
              },
              {
                "kind": "account",
                "path": "agreement.offerId",
                "account": "agreement"
              }
            ]
          }
        },
        {
          "name": "authority",
          "docs": [
            "Acting party (checked per instruction); any signer for permissionless timeouts."
          ],
          "signer": true
        },
        {
          "name": "payer",
          "docs": [
            "Explicit fee/rent payer for any destination account that must be created."
          ],
          "writable": true,
          "signer": true
        },
        {
          "name": "sponsor",
          "writable": true
        },
        {
          "name": "contributor"
        },
        {
          "name": "projectMint"
        },
        {
          "name": "stableMint"
        },
        {
          "name": "projectVault",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "account",
                "path": "agreement"
              },
              {
                "kind": "account",
                "path": "tokenProgram"
              },
              {
                "kind": "account",
                "path": "projectMint"
              }
            ],
            "program": {
              "kind": "const",
              "value": [
                140,
                151,
                37,
                143,
                78,
                36,
                137,
                241,
                187,
                61,
                16,
                41,
                20,
                142,
                13,
                131,
                11,
                90,
                19,
                153,
                218,
                255,
                16,
                132,
                4,
                142,
                123,
                216,
                219,
                233,
                248,
                89
              ]
            }
          }
        },
        {
          "name": "stableVault",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "account",
                "path": "agreement"
              },
              {
                "kind": "account",
                "path": "tokenProgram"
              },
              {
                "kind": "account",
                "path": "stableMint"
              }
            ],
            "program": {
              "kind": "const",
              "value": [
                140,
                151,
                37,
                143,
                78,
                36,
                137,
                241,
                187,
                61,
                16,
                41,
                20,
                142,
                13,
                131,
                11,
                90,
                19,
                153,
                218,
                255,
                16,
                132,
                4,
                142,
                123,
                216,
                219,
                233,
                248,
                89
              ]
            }
          }
        },
        {
          "name": "contributorProjectAta",
          "writable": true
        },
        {
          "name": "contributorStableAta",
          "writable": true
        },
        {
          "name": "sponsorProjectAta",
          "writable": true
        },
        {
          "name": "sponsorStableAta",
          "writable": true
        },
        {
          "name": "tokenProgram",
          "address": "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
        },
        {
          "name": "associatedTokenProgram",
          "address": "ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL"
        },
        {
          "name": "systemProgram",
          "address": "11111111111111111111111111111111"
        }
      ],
      "args": []
    },
    {
      "name": "initConfig",
      "discriminator": [
        23,
        235,
        115,
        232,
        168,
        96,
        1,
        231
      ],
      "accounts": [
        {
          "name": "admin",
          "writable": true,
          "signer": true
        },
        {
          "name": "config",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "const",
                "value": [
                  99,
                  104,
                  101,
                  98,
                  108,
                  101,
                  114,
                  45,
                  99,
                  111,
                  110,
                  102,
                  105,
                  103,
                  45,
                  118,
                  49
                ]
              },
              {
                "kind": "account",
                "path": "admin"
              }
            ]
          }
        },
        {
          "name": "systemProgram",
          "address": "11111111111111111111111111111111"
        }
      ],
      "args": []
    },
    {
      "name": "openDispute",
      "docs": [
        "Sponsor opens a dispute before review due."
      ],
      "discriminator": [
        137,
        25,
        99,
        119,
        23,
        223,
        161,
        42
      ],
      "accounts": [
        {
          "name": "agreement",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "const",
                "value": [
                  99,
                  104,
                  101,
                  98,
                  108,
                  101,
                  114,
                  45,
                  97,
                  103,
                  114,
                  101,
                  101,
                  109,
                  101,
                  110,
                  116,
                  45,
                  118,
                  49
                ]
              },
              {
                "kind": "account",
                "path": "agreement.sponsor",
                "account": "agreement"
              },
              {
                "kind": "account",
                "path": "agreement.offerId",
                "account": "agreement"
              }
            ]
          }
        },
        {
          "name": "actor",
          "signer": true
        }
      ],
      "args": [
        {
          "name": "disputeDigest",
          "type": {
            "array": [
              "u8",
              32
            ]
          }
        }
      ]
    },
    {
      "name": "refundExpired",
      "docs": [
        "Anyone: refund the sponsor after acceptance or delivery expiry."
      ],
      "discriminator": [
        118,
        153,
        164,
        244,
        40,
        128,
        242,
        250
      ],
      "accounts": [
        {
          "name": "agreement",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "const",
                "value": [
                  99,
                  104,
                  101,
                  98,
                  108,
                  101,
                  114,
                  45,
                  97,
                  103,
                  114,
                  101,
                  101,
                  109,
                  101,
                  110,
                  116,
                  45,
                  118,
                  49
                ]
              },
              {
                "kind": "account",
                "path": "agreement.sponsor",
                "account": "agreement"
              },
              {
                "kind": "account",
                "path": "agreement.offerId",
                "account": "agreement"
              }
            ]
          }
        },
        {
          "name": "authority",
          "docs": [
            "Acting party (checked per instruction); any signer for permissionless timeouts."
          ],
          "signer": true
        },
        {
          "name": "payer",
          "docs": [
            "Explicit fee/rent payer for any destination account that must be created."
          ],
          "writable": true,
          "signer": true
        },
        {
          "name": "sponsor",
          "writable": true
        },
        {
          "name": "contributor"
        },
        {
          "name": "projectMint"
        },
        {
          "name": "stableMint"
        },
        {
          "name": "projectVault",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "account",
                "path": "agreement"
              },
              {
                "kind": "account",
                "path": "tokenProgram"
              },
              {
                "kind": "account",
                "path": "projectMint"
              }
            ],
            "program": {
              "kind": "const",
              "value": [
                140,
                151,
                37,
                143,
                78,
                36,
                137,
                241,
                187,
                61,
                16,
                41,
                20,
                142,
                13,
                131,
                11,
                90,
                19,
                153,
                218,
                255,
                16,
                132,
                4,
                142,
                123,
                216,
                219,
                233,
                248,
                89
              ]
            }
          }
        },
        {
          "name": "stableVault",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "account",
                "path": "agreement"
              },
              {
                "kind": "account",
                "path": "tokenProgram"
              },
              {
                "kind": "account",
                "path": "stableMint"
              }
            ],
            "program": {
              "kind": "const",
              "value": [
                140,
                151,
                37,
                143,
                78,
                36,
                137,
                241,
                187,
                61,
                16,
                41,
                20,
                142,
                13,
                131,
                11,
                90,
                19,
                153,
                218,
                255,
                16,
                132,
                4,
                142,
                123,
                216,
                219,
                233,
                248,
                89
              ]
            }
          }
        },
        {
          "name": "contributorProjectAta",
          "writable": true
        },
        {
          "name": "contributorStableAta",
          "writable": true
        },
        {
          "name": "sponsorProjectAta",
          "writable": true
        },
        {
          "name": "sponsorStableAta",
          "writable": true
        },
        {
          "name": "tokenProgram",
          "address": "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
        },
        {
          "name": "associatedTokenProgram",
          "address": "ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL"
        },
        {
          "name": "systemProgram",
          "address": "11111111111111111111111111111111"
        }
      ],
      "args": []
    },
    {
      "name": "removeMint",
      "docs": [
        "Remove a mint from the allowlist. Existing agreements are unaffected."
      ],
      "discriminator": [
        113,
        35,
        250,
        141,
        254,
        115,
        233,
        5
      ],
      "accounts": [
        {
          "name": "admin",
          "signer": true,
          "relations": [
            "config"
          ]
        },
        {
          "name": "config",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "const",
                "value": [
                  99,
                  104,
                  101,
                  98,
                  108,
                  101,
                  114,
                  45,
                  99,
                  111,
                  110,
                  102,
                  105,
                  103,
                  45,
                  118,
                  49
                ]
              },
              {
                "kind": "account",
                "path": "admin"
              }
            ]
          }
        },
        {
          "name": "mint"
        }
      ],
      "args": [
        {
          "name": "stable",
          "type": "bool"
        }
      ]
    },
    {
      "name": "revokeCancel",
      "docs": [
        "Party withdraws its own pending cancellation approval."
      ],
      "discriminator": [
        240,
        185,
        98,
        236,
        176,
        181,
        198,
        110
      ],
      "accounts": [
        {
          "name": "agreement",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "const",
                "value": [
                  99,
                  104,
                  101,
                  98,
                  108,
                  101,
                  114,
                  45,
                  97,
                  103,
                  114,
                  101,
                  101,
                  109,
                  101,
                  110,
                  116,
                  45,
                  118,
                  49
                ]
              },
              {
                "kind": "account",
                "path": "agreement.sponsor",
                "account": "agreement"
              },
              {
                "kind": "account",
                "path": "agreement.offerId",
                "account": "agreement"
              }
            ]
          }
        },
        {
          "name": "actor",
          "signer": true
        }
      ],
      "args": []
    },
    {
      "name": "revokeConsent",
      "docs": [
        "Reviewer withdraws consent before it is used. Rent returns to the reviewer."
      ],
      "discriminator": [
        36,
        0,
        100,
        148,
        132,
        131,
        112,
        76
      ],
      "accounts": [
        {
          "name": "reviewer",
          "writable": true,
          "signer": true,
          "relations": [
            "consent"
          ]
        },
        {
          "name": "consent",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "const",
                "value": [
                  99,
                  104,
                  101,
                  98,
                  108,
                  101,
                  114,
                  45,
                  99,
                  111,
                  110,
                  115,
                  101,
                  110,
                  116,
                  45,
                  118,
                  49
                ]
              },
              {
                "kind": "account",
                "path": "consent.sponsor",
                "account": "reviewerConsent"
              },
              {
                "kind": "account",
                "path": "consent.offerId",
                "account": "reviewerConsent"
              },
              {
                "kind": "account",
                "path": "reviewer"
              }
            ]
          }
        }
      ],
      "args": []
    },
    {
      "name": "rule",
      "docs": [
        "Named reviewer rules before dispute due.",
        "Contributor award unlocks the payout choice; sponsor award refunds both reserves."
      ],
      "discriminator": [
        66,
        78,
        245,
        75,
        110,
        83,
        136,
        172
      ],
      "accounts": [
        {
          "name": "agreement",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "const",
                "value": [
                  99,
                  104,
                  101,
                  98,
                  108,
                  101,
                  114,
                  45,
                  97,
                  103,
                  114,
                  101,
                  101,
                  109,
                  101,
                  110,
                  116,
                  45,
                  118,
                  49
                ]
              },
              {
                "kind": "account",
                "path": "agreement.sponsor",
                "account": "agreement"
              },
              {
                "kind": "account",
                "path": "agreement.offerId",
                "account": "agreement"
              }
            ]
          }
        },
        {
          "name": "authority",
          "docs": [
            "Acting party (checked per instruction); any signer for permissionless timeouts."
          ],
          "signer": true
        },
        {
          "name": "payer",
          "docs": [
            "Explicit fee/rent payer for any destination account that must be created."
          ],
          "writable": true,
          "signer": true
        },
        {
          "name": "sponsor",
          "writable": true
        },
        {
          "name": "contributor"
        },
        {
          "name": "projectMint"
        },
        {
          "name": "stableMint"
        },
        {
          "name": "projectVault",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "account",
                "path": "agreement"
              },
              {
                "kind": "account",
                "path": "tokenProgram"
              },
              {
                "kind": "account",
                "path": "projectMint"
              }
            ],
            "program": {
              "kind": "const",
              "value": [
                140,
                151,
                37,
                143,
                78,
                36,
                137,
                241,
                187,
                61,
                16,
                41,
                20,
                142,
                13,
                131,
                11,
                90,
                19,
                153,
                218,
                255,
                16,
                132,
                4,
                142,
                123,
                216,
                219,
                233,
                248,
                89
              ]
            }
          }
        },
        {
          "name": "stableVault",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "account",
                "path": "agreement"
              },
              {
                "kind": "account",
                "path": "tokenProgram"
              },
              {
                "kind": "account",
                "path": "stableMint"
              }
            ],
            "program": {
              "kind": "const",
              "value": [
                140,
                151,
                37,
                143,
                78,
                36,
                137,
                241,
                187,
                61,
                16,
                41,
                20,
                142,
                13,
                131,
                11,
                90,
                19,
                153,
                218,
                255,
                16,
                132,
                4,
                142,
                123,
                216,
                219,
                233,
                248,
                89
              ]
            }
          }
        },
        {
          "name": "contributorProjectAta",
          "writable": true
        },
        {
          "name": "contributorStableAta",
          "writable": true
        },
        {
          "name": "sponsorProjectAta",
          "writable": true
        },
        {
          "name": "sponsorStableAta",
          "writable": true
        },
        {
          "name": "tokenProgram",
          "address": "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
        },
        {
          "name": "associatedTokenProgram",
          "address": "ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL"
        },
        {
          "name": "systemProgram",
          "address": "11111111111111111111111111111111"
        }
      ],
      "args": [
        {
          "name": "award",
          "type": {
            "defined": {
              "name": "award"
            }
          }
        }
      ]
    },
    {
      "name": "submit",
      "docs": [
        "Contributor records the delivery digest before the delivery deadline."
      ],
      "discriminator": [
        88,
        166,
        102,
        181,
        162,
        127,
        170,
        48
      ],
      "accounts": [
        {
          "name": "agreement",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "const",
                "value": [
                  99,
                  104,
                  101,
                  98,
                  108,
                  101,
                  114,
                  45,
                  97,
                  103,
                  114,
                  101,
                  101,
                  109,
                  101,
                  110,
                  116,
                  45,
                  118,
                  49
                ]
              },
              {
                "kind": "account",
                "path": "agreement.sponsor",
                "account": "agreement"
              },
              {
                "kind": "account",
                "path": "agreement.offerId",
                "account": "agreement"
              }
            ]
          }
        },
        {
          "name": "actor",
          "signer": true
        }
      ],
      "args": [
        {
          "name": "evidenceDigest",
          "type": {
            "array": [
              "u8",
              32
            ]
          }
        },
        {
          "name": "evidenceId",
          "type": {
            "array": [
              "u8",
              16
            ]
          }
        }
      ]
    },
    {
      "name": "withdrawBeforeAccept",
      "docs": [
        "Sponsor withdraws both reserves before the contributor accepts."
      ],
      "discriminator": [
        103,
        31,
        72,
        109,
        134,
        62,
        48,
        158
      ],
      "accounts": [
        {
          "name": "agreement",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "const",
                "value": [
                  99,
                  104,
                  101,
                  98,
                  108,
                  101,
                  114,
                  45,
                  97,
                  103,
                  114,
                  101,
                  101,
                  109,
                  101,
                  110,
                  116,
                  45,
                  118,
                  49
                ]
              },
              {
                "kind": "account",
                "path": "agreement.sponsor",
                "account": "agreement"
              },
              {
                "kind": "account",
                "path": "agreement.offerId",
                "account": "agreement"
              }
            ]
          }
        },
        {
          "name": "authority",
          "docs": [
            "Acting party (checked per instruction); any signer for permissionless timeouts."
          ],
          "signer": true
        },
        {
          "name": "payer",
          "docs": [
            "Explicit fee/rent payer for any destination account that must be created."
          ],
          "writable": true,
          "signer": true
        },
        {
          "name": "sponsor",
          "writable": true
        },
        {
          "name": "contributor"
        },
        {
          "name": "projectMint"
        },
        {
          "name": "stableMint"
        },
        {
          "name": "projectVault",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "account",
                "path": "agreement"
              },
              {
                "kind": "account",
                "path": "tokenProgram"
              },
              {
                "kind": "account",
                "path": "projectMint"
              }
            ],
            "program": {
              "kind": "const",
              "value": [
                140,
                151,
                37,
                143,
                78,
                36,
                137,
                241,
                187,
                61,
                16,
                41,
                20,
                142,
                13,
                131,
                11,
                90,
                19,
                153,
                218,
                255,
                16,
                132,
                4,
                142,
                123,
                216,
                219,
                233,
                248,
                89
              ]
            }
          }
        },
        {
          "name": "stableVault",
          "writable": true,
          "pda": {
            "seeds": [
              {
                "kind": "account",
                "path": "agreement"
              },
              {
                "kind": "account",
                "path": "tokenProgram"
              },
              {
                "kind": "account",
                "path": "stableMint"
              }
            ],
            "program": {
              "kind": "const",
              "value": [
                140,
                151,
                37,
                143,
                78,
                36,
                137,
                241,
                187,
                61,
                16,
                41,
                20,
                142,
                13,
                131,
                11,
                90,
                19,
                153,
                218,
                255,
                16,
                132,
                4,
                142,
                123,
                216,
                219,
                233,
                248,
                89
              ]
            }
          }
        },
        {
          "name": "contributorProjectAta",
          "writable": true
        },
        {
          "name": "contributorStableAta",
          "writable": true
        },
        {
          "name": "sponsorProjectAta",
          "writable": true
        },
        {
          "name": "sponsorStableAta",
          "writable": true
        },
        {
          "name": "tokenProgram",
          "address": "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
        },
        {
          "name": "associatedTokenProgram",
          "address": "ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL"
        },
        {
          "name": "systemProgram",
          "address": "11111111111111111111111111111111"
        }
      ],
      "args": []
    }
  ],
  "accounts": [
    {
      "name": "agreement",
      "discriminator": [
        83,
        212,
        5,
        110,
        225,
        249,
        197,
        84
      ]
    },
    {
      "name": "config",
      "discriminator": [
        155,
        12,
        170,
        224,
        30,
        250,
        204,
        130
      ]
    },
    {
      "name": "reviewerConsent",
      "discriminator": [
        204,
        172,
        152,
        244,
        214,
        167,
        0,
        164
      ]
    }
  ],
  "events": [
    {
      "name": "agreementEvent",
      "discriminator": [
        237,
        18,
        184,
        9,
        113,
        29,
        59,
        172
      ]
    }
  ],
  "errors": [
    {
      "code": 6000,
      "name": "duplicateParties",
      "msg": "Sponsor, contributor and reviewer must be three distinct wallets"
    },
    {
      "code": 6001,
      "name": "sameMint",
      "msg": "Project and stablecoin reserves must use different mints"
    },
    {
      "code": 6002,
      "name": "mintNotAllowed",
      "msg": "Mint is not an allowlisted test mint for this role"
    },
    {
      "code": 6003,
      "name": "decimalsMismatch",
      "msg": "Mint decimals do not match configuration"
    },
    {
      "code": 6004,
      "name": "freezableMint",
      "msg": "Mint must not have a freeze authority"
    },
    {
      "code": 6005,
      "name": "zeroAmount",
      "msg": "Amounts must be positive"
    },
    {
      "code": 6006,
      "name": "fallbackTooLarge",
      "msg": "Fallback amount exceeds the stablecoin reserve"
    },
    {
      "code": 6007,
      "name": "invalidDeadlines",
      "msg": "Deadlines must satisfy now < accept < deliver <= horizon"
    },
    {
      "code": 6008,
      "name": "invalidDuration",
      "msg": "Review and dispute durations must be within bounds"
    },
    {
      "code": 6009,
      "name": "overflow",
      "msg": "Arithmetic overflow"
    },
    {
      "code": 6010,
      "name": "consentMismatch",
      "msg": "Reviewer consent does not match these terms"
    },
    {
      "code": 6011,
      "name": "consentExpired",
      "msg": "Reviewer consent has expired"
    },
    {
      "code": 6012,
      "name": "invalidConsentExpiry",
      "msg": "Consent expiry is invalid"
    },
    {
      "code": 6013,
      "name": "invalidState",
      "msg": "Action is not permitted in the agreement's current state"
    },
    {
      "code": 6014,
      "name": "deadlinePassed",
      "msg": "Deadline for this action has passed"
    },
    {
      "code": 6015,
      "name": "notYetEligible",
      "msg": "This timeout is not yet eligible"
    },
    {
      "code": 6016,
      "name": "unauthorized",
      "msg": "Signer is not authorised for this action"
    },
    {
      "code": 6017,
      "name": "termsHashMismatch",
      "msg": "Terms hash does not match the pinned version"
    },
    {
      "code": 6018,
      "name": "insufficientReserve",
      "msg": "Vault holds less than the agreed reserve"
    },
    {
      "code": 6019,
      "name": "staleApproval",
      "msg": "Cancellation approval is stale for the current state"
    },
    {
      "code": 6020,
      "name": "emptyDigest",
      "msg": "Digest must not be empty"
    },
    {
      "code": 6021,
      "name": "configFull",
      "msg": "Configuration list is full"
    },
    {
      "code": 6022,
      "name": "wrongAccount",
      "msg": "Account does not belong to this agreement"
    }
  ],
  "types": [
    {
      "name": "agreement",
      "docs": [
        "One fixed-price milestone. Seeds: [AGREEMENT_SEED, sponsor, offer_id].",
        "Never closed: the terminal record doubles as a tombstone preventing",
        "re-initialisation of the same agreement ID."
      ],
      "type": {
        "kind": "struct",
        "fields": [
          {
            "name": "version",
            "type": "u8"
          },
          {
            "name": "bump",
            "type": "u8"
          },
          {
            "name": "state",
            "type": {
              "defined": {
                "name": "agreementState"
              }
            }
          },
          {
            "name": "outcome",
            "type": {
              "defined": {
                "name": "outcome"
              }
            }
          },
          {
            "name": "claimBasis",
            "type": {
              "defined": {
                "name": "claimBasis"
              }
            }
          },
          {
            "name": "stateNonce",
            "docs": [
              "Incremented on every state transition; binds cancellation approvals."
            ],
            "type": "u32"
          },
          {
            "name": "config",
            "type": "pubkey"
          },
          {
            "name": "offerId",
            "type": {
              "array": [
                "u8",
                16
              ]
            }
          },
          {
            "name": "termsHash",
            "type": {
              "array": [
                "u8",
                32
              ]
            }
          },
          {
            "name": "evidencePolicyHash",
            "type": {
              "array": [
                "u8",
                32
              ]
            }
          },
          {
            "name": "sponsor",
            "type": "pubkey"
          },
          {
            "name": "contributor",
            "type": "pubkey"
          },
          {
            "name": "reviewer",
            "type": "pubkey"
          },
          {
            "name": "projectMint",
            "type": "pubkey"
          },
          {
            "name": "stableMint",
            "type": "pubkey"
          },
          {
            "name": "projectDecimals",
            "type": "u8"
          },
          {
            "name": "stableDecimals",
            "type": "u8"
          },
          {
            "name": "projectAmount",
            "type": "u64"
          },
          {
            "name": "stableAmount",
            "type": "u64"
          },
          {
            "name": "fallbackStableAmount",
            "type": "u64"
          },
          {
            "name": "acceptDeadline",
            "type": "i64"
          },
          {
            "name": "deliverDeadline",
            "type": "i64"
          },
          {
            "name": "reviewDuration",
            "type": "i64"
          },
          {
            "name": "disputeDuration",
            "type": "i64"
          },
          {
            "name": "createdAt",
            "type": "i64"
          },
          {
            "name": "acceptedAt",
            "type": "i64"
          },
          {
            "name": "submittedAt",
            "type": "i64"
          },
          {
            "name": "reviewDue",
            "type": "i64"
          },
          {
            "name": "evidenceDigest",
            "type": {
              "array": [
                "u8",
                32
              ]
            }
          },
          {
            "name": "evidenceId",
            "type": {
              "array": [
                "u8",
                16
              ]
            }
          },
          {
            "name": "disputedAt",
            "type": "i64"
          },
          {
            "name": "disputeDue",
            "type": "i64"
          },
          {
            "name": "disputeDigest",
            "type": {
              "array": [
                "u8",
                32
              ]
            }
          },
          {
            "name": "approvedAt",
            "type": "i64"
          },
          {
            "name": "ruledAt",
            "type": "i64"
          },
          {
            "name": "cancelSponsorNonce",
            "docs": [
              "state_nonce at which each party approved mutual cancellation (0 = none)."
            ],
            "type": "u32"
          },
          {
            "name": "cancelContributorNonce",
            "type": "u32"
          },
          {
            "name": "settledAt",
            "type": "i64"
          },
          {
            "name": "settledSlot",
            "type": "u64"
          },
          {
            "name": "paidProjectToContributor",
            "type": "u64"
          },
          {
            "name": "paidStableToContributor",
            "type": "u64"
          },
          {
            "name": "paidProjectToSponsor",
            "type": "u64"
          },
          {
            "name": "paidStableToSponsor",
            "type": "u64"
          },
          {
            "name": "surplusProjectToSponsor",
            "docs": [
              "Unsolicited deposits returned to the sponsor at settlement."
            ],
            "type": "u64"
          },
          {
            "name": "surplusStableToSponsor",
            "type": "u64"
          }
        ]
      }
    },
    {
      "name": "agreementEvent",
      "type": {
        "kind": "struct",
        "fields": [
          {
            "name": "agreement",
            "type": "pubkey"
          },
          {
            "name": "kind",
            "type": "u8"
          },
          {
            "name": "state",
            "type": "u8"
          },
          {
            "name": "outcome",
            "type": "u8"
          },
          {
            "name": "stateNonce",
            "type": "u32"
          },
          {
            "name": "unixTimestamp",
            "type": "i64"
          }
        ]
      }
    },
    {
      "name": "agreementState",
      "type": {
        "kind": "enum",
        "variants": [
          {
            "name": "funded"
          },
          {
            "name": "active"
          },
          {
            "name": "inReview"
          },
          {
            "name": "disputed"
          },
          {
            "name": "claimable"
          },
          {
            "name": "closed"
          }
        ]
      }
    },
    {
      "name": "award",
      "type": {
        "kind": "enum",
        "variants": [
          {
            "name": "contributor"
          },
          {
            "name": "sponsor"
          }
        ]
      }
    },
    {
      "name": "claimBasis",
      "type": {
        "kind": "enum",
        "variants": [
          {
            "name": "none"
          },
          {
            "name": "approved"
          },
          {
            "name": "ruling"
          },
          {
            "name": "silentReview"
          }
        ]
      }
    },
    {
      "name": "config",
      "docs": [
        "Allowlist of standard SPL test mints this deployment settles in.",
        "Seeds: [CONFIG_SEED, admin]. Clients pin the expected config address in",
        "versioned environment configuration."
      ],
      "type": {
        "kind": "struct",
        "fields": [
          {
            "name": "version",
            "type": "u8"
          },
          {
            "name": "bump",
            "type": "u8"
          },
          {
            "name": "admin",
            "type": "pubkey"
          },
          {
            "name": "stableMints",
            "type": {
              "vec": {
                "defined": {
                  "name": "mintEntry"
                }
              }
            }
          },
          {
            "name": "projectMints",
            "type": {
              "vec": {
                "defined": {
                  "name": "mintEntry"
                }
              }
            }
          }
        ]
      }
    },
    {
      "name": "mintEntry",
      "type": {
        "kind": "struct",
        "fields": [
          {
            "name": "mint",
            "type": "pubkey"
          },
          {
            "name": "decimals",
            "type": "u8"
          }
        ]
      }
    },
    {
      "name": "outcome",
      "type": {
        "kind": "enum",
        "variants": [
          {
            "name": "none"
          },
          {
            "name": "claimedProject"
          },
          {
            "name": "claimedStable"
          },
          {
            "name": "withdrawnBeforeAccept"
          },
          {
            "name": "refundedAcceptExpired"
          },
          {
            "name": "refundedDeliveryExpired"
          },
          {
            "name": "refundedByRuling"
          },
          {
            "name": "fallbackPaid"
          },
          {
            "name": "mutuallyCancelled"
          }
        ]
      }
    },
    {
      "name": "payoutChoice",
      "type": {
        "kind": "enum",
        "variants": [
          {
            "name": "projectTokens"
          },
          {
            "name": "stablecoin"
          }
        ]
      }
    },
    {
      "name": "reviewerConsent",
      "docs": [
        "Reviewer's explicit consent to a specific terms hash.",
        "Seeds: [CONSENT_SEED, sponsor, offer_id]. Closed (rent to reviewer) when",
        "consumed by `create_and_fund`, or by `revoke_consent`."
      ],
      "type": {
        "kind": "struct",
        "fields": [
          {
            "name": "version",
            "type": "u8"
          },
          {
            "name": "bump",
            "type": "u8"
          },
          {
            "name": "reviewer",
            "type": "pubkey"
          },
          {
            "name": "sponsor",
            "type": "pubkey"
          },
          {
            "name": "offerId",
            "type": {
              "array": [
                "u8",
                16
              ]
            }
          },
          {
            "name": "termsHash",
            "type": {
              "array": [
                "u8",
                32
              ]
            }
          },
          {
            "name": "expiresAt",
            "type": "i64"
          },
          {
            "name": "createdAt",
            "type": "i64"
          }
        ]
      }
    },
    {
      "name": "termsInput",
      "docs": [
        "All agreed terms, passed to `create_and_fund` and hashed canonically."
      ],
      "type": {
        "kind": "struct",
        "fields": [
          {
            "name": "offerId",
            "type": {
              "array": [
                "u8",
                16
              ]
            }
          },
          {
            "name": "contributor",
            "type": "pubkey"
          },
          {
            "name": "reviewer",
            "type": "pubkey"
          },
          {
            "name": "projectMint",
            "type": "pubkey"
          },
          {
            "name": "stableMint",
            "type": "pubkey"
          },
          {
            "name": "projectAmount",
            "type": "u64"
          },
          {
            "name": "stableAmount",
            "type": "u64"
          },
          {
            "name": "fallbackStableAmount",
            "type": "u64"
          },
          {
            "name": "acceptDeadline",
            "type": "i64"
          },
          {
            "name": "deliverDeadline",
            "type": "i64"
          },
          {
            "name": "reviewDuration",
            "type": "i64"
          },
          {
            "name": "disputeDuration",
            "type": "i64"
          },
          {
            "name": "evidencePolicyHash",
            "type": {
              "array": [
                "u8",
                32
              ]
            }
          }
        ]
      }
    }
  ]
};
