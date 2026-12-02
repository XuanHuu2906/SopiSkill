package com.sopiskill.core.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

class Fsrs6SchedulerTest {

    private final Fsrs6Scheduler scheduler = new Fsrs6Scheduler();

    @Test
    void retrievabilityAtStabilityEqualsNinetyPercent() {
        assertThat(scheduler.retrievability(5.0, 5.0)).isCloseTo(0.90, within(1e-6));
        assertThat(scheduler.retrievability(12.5, 12.5)).isCloseTo(0.90, within(1e-6));
        assertThat(scheduler.retrievability(0.0, 5.0)).isCloseTo(1.0, within(1e-9));
        assertThat(scheduler.retrievability(45.0, 3.0)).isLessThan(0.50);
    }

    @Test
    void initialStateOrdersStabilityAcrossRatings() {
        var again = scheduler.initialState(1);
        var hard = scheduler.initialState(2);
        var good = scheduler.initialState(3);
        var easy = scheduler.initialState(4);

        assertThat(again.nextState()).isEqualTo(3);
        assertThat(again.nextLapses()).isEqualTo(1);
        assertThat(good.nextState()).isEqualTo(2);
        assertThat(good.nextLapses()).isZero();
        assertThat(again.nextStability()).isLessThan(hard.nextStability());
        assertThat(hard.nextStability()).isLessThan(good.nextStability());
        assertThat(good.nextStability()).isLessThan(easy.nextStability());
        assertThat(scheduler.nextIntervalDays(good.nextStability())).isCloseTo(good.nextStability(), within(1e-3));
    }

    @Test
    void reviewLapseDropsStabilityAndIncrementsLapses() {
        var state = new Fsrs6Scheduler.CardState(2, 10.0, 5.0, 3, 0);
        var recall = scheduler.review(state, 3, 10.0);
        var lapse = scheduler.review(state, 1, 10.0);

        assertThat(recall.nextStability()).isGreaterThan(10.0);
        assertThat(recall.nextLapses()).isZero();
        assertThat(lapse.nextState()).isEqualTo(3);
        assertThat(lapse.nextLapses()).isEqualTo(1);
        assertThat(lapse.nextStability()).isLessThan(10.0);
        assertThat(lapse.intervalHours()).isLessThanOrEqualTo(24L);
    }

    @Test
    void inferObjectiveRatingMapsCorrectnessHintsAndLatency() {
        assertThat(Fsrs6Scheduler.inferObjectiveRating(false, false, 3000, null)).isEqualTo(1);
        assertThat(Fsrs6Scheduler.inferObjectiveRating(true, true, 3000, null)).isEqualTo(2);
        assertThat(Fsrs6Scheduler.inferObjectiveRating(true, false, 30000, null)).isEqualTo(2);
        assertThat(Fsrs6Scheduler.inferObjectiveRating(true, false, 4000, "exact")).isEqualTo(4);
        assertThat(Fsrs6Scheduler.inferObjectiveRating(true, false, 12000, "exact")).isEqualTo(3);
        assertThat(Fsrs6Scheduler.inferObjectiveRating(true, false, 4000, "almost")).isEqualTo(2);
    }
}
