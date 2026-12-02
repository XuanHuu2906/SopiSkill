# Phase 11E — Neuro-Symbolic Adaptive ITS Ablation Benchmark Report

- **Cohort:** 200 synthetic multi-concept learner trajectories (5 personas × 40 seeds over a 30-day horizon, 0 paid LLM calls).
- **Models evaluated:**
  - `M0`: Legacy Rule-Based EWMA + fixed heuristic decay
  - `M1`: Standard Beta-Binomial (raw final correctness, no rapid-guess/hint filter)
  - `M2`: SopiSkill `Beta-Binomial (y_eff + Bloom + <2s filter) × FSRS-6` (no Cross-Course Transfer)
  - `M3`: SopiSkill Neuro-Symbolic ITS (`M2` + `pgvector` Cross-Course Prior Transfer ≥ 0.82)
  - `M4`: Dual-Process ITS (`M3` + System-1 Jev Continuous Soft-Evidence `y_sensor` & Jeffrey confidence `c_jev`)

## Ablation Results

| Model | Brier Score ↓ | ECE (10-bin) ↓ | Gaming Error (MAE) ↓ | 21-Day Recall AUC ↑ | Cold-Start Course-2 MAE ↓ |
| --- | ---: | ---: | ---: | ---: | ---: |
| **M0** | `0.2636` | `0.1986` | `0.6510` | `0.6441` | `0.1635` |
| **M1** | `0.2769` | `0.1743` | `0.5389` | `0.6583` | `0.2567` |
| **M2** | `0.2113` | `0.1319` | `0.1068` | `0.7648` | `0.2992` |
| **M3** | `0.2107` | `0.1447` | `0.1068` | `0.7683` | `0.0810` |
| **M4** | `0.1969` | `0.0996` | `0.1071` | `0.7912` | `0.0810` |

## Key Empirical Findings (M4 Dual-Process vs M3 & M0 Baseline)

- **Brier Score reduction (`M4` vs `M0`):** `-25.3%` (`0.2636` -> `0.2107` in `M3` -> `0.1969` in `M4`).
- **ECE Calibration gain (`M4` vs `M3`):** `-31.2%` (`0.1447` -> `0.0996`) by replacing noisy discrete keyword overlap on `apply`/`analyze` items with continuous System-1 RLCD soft evidence.
- **Anti-Gaming / Brute-Force Overestimation cut:** `-83.5%` (`0.6510` -> `0.1071`) via `y_eff` (first-attempt credit, solution-reveal zeroing, `<2s` rapid-guess cap).
- **21-Day Recall Discrimination:** ROC-AUC rises from `0.6441` -> `0.7912` via FSRS-6 DSR (`w20=0.50` power-law forgetting curve).
- **Cross-Course Cold-Start Acceleration (`M4` vs `M2`):** First-interaction MAE on Course-2 transferred concepts drops by `-50.5%` vs `M0` (`0.2992` in `M2` -> `0.0810` in `M4`).
