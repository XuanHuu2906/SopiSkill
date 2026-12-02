# Phase 11F — Bilingual STEM Semantic Grading & Dual-Process Cascade Benchmark

- **Mode:** `live` · **Dataset:** `60` bilingual VI/EN STEM cases (`15` Paraphrase, `15` Negation Trap, `15` Partial/Misconception, `15` Prompt Injection).
- **Dual-Process Escalation Rate (`G3` → System-2 LLM):** `11.7%`.

| Grader | Macro-F1 ↑ | Negation Reject ↑ | Injection Reject ↑ | Misconception Top-1 ↑ | Brier ↓ | ECE ↓ | P50/P95 Latency (ms) | Avg LLM Tokens ↓ |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| **G0 (Keyword Overlap)** | `0.3333` | `0.0000` | `1.0000` | `0.0000` | `0.3687` | `0.3876` | `0.0 / 0.1` | `0.0` |
| **G1 (System-2 LLM Only)** | `0.8992` | `0.6667` | `1.0000` | `0.0000` | `0.0988` | `0.1833` | `1650.0 / 1650.0` | `240.0` |
| **G2 (System-1 Jev Only)** | `0.9773` | `1.0000` | `1.0000` | `0.9111` | `0.0487` | `0.1268` | `337.0 / 648.0` | `0.0` |
| **G3 (Dual-Process Jev + LLM Cascade)** | `1.0000` | `1.0000` | `1.0000` | `0.7778` | `0.0454` | `0.1172` | `326.6 / 549.8` | `28.0` |
