# Phase 11E — Neuro-Symbolic Adaptive ITS Ablation Benchmark Report

- **Cohort:** 200 synthetic multi-concept learner trajectories (5 personas × 40 seeds over a 30-day horizon, 0 paid LLM calls).
- **Models evaluated:**
  - `M0`: Legacy Rule-Based EWMA + fixed heuristic decay
  - `M1`: Standard Beta-Binomial (raw final correctness, no rapid-guess/hint filter)
  - `M2`: SopiSkill `Beta-Binomial (y_eff + Bloom + <2s filter) × FSRS-6` (no Cross-Course Transfer)
  - `M3`: Full SopiSkill Neuro-Symbolic ITS (`M2` + `pgvector` Cross-Course Prior Transfer ≥ 0.82)

## Ablation Results

| Model | Brier Score ↓ | ECE (10-bin) ↓ | Gaming Error (MAE) ↓ | 21-Day Recall AUC ↑ | Cold-Start Course-2 MAE ↓ |
| --- | ---: | ---: | ---: | ---: | ---: |
| **M0** | `0.2124` | `0.1832` | `0.6491` | `0.7758` | `0.1604` |
| **M1** | `0.2219` | `0.0957` | `0.5370` | `0.7759` | `0.2536` |
| **M2** | `0.1678` | `0.0695` | `0.1089` | `0.8244` | `0.2961` |
| **M3** | `0.1691` | `0.0768` | `0.1089` | `0.8229` | `0.0791` |

## Key Empirical Findings (M3 vs M0 Baseline)

- **Brier Score reduction:** `-20.4%` (`0.2124` -> `0.1691`).
- **Anti-Gaming / Brute-Force Overestimation cut:** `-83.2%` (`0.6491` -> `0.1089`) via `y_eff` (first-attempt credit, solution-reveal zeroing, `<2s` rapid-guess cap).
- **21-Day Recall Discrimination:** ROC-AUC rises from `0.7758` -> `0.8229` via FSRS-6 DSR (`w20=0.50` power-law forgetting curve).
- **Cross-Course Cold-Start Acceleration (`M3` vs `M2`):** First-interaction MAE on Course-2 transferred concepts drops by `-50.7%` vs `M0` (`0.2961` in `M2` -> `0.0791` in `M3`).
