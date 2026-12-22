#[path = "../native/timer_effects.rs"]
mod effects;
use effects::*;
use std::ptr::null_mut;
#[test]
fn valid_configurations() {
    for mask in -16..32 {
        assert_eq!(valid_effects(mask), matches!(mask, 1..=7 | 12..=15), "mask={mask}");
        assert_eq!(Java_cc0_temporalfractions_a0he7vjet48_TimerEffectsNative_valid(null_mut(),null_mut(),mask), u8::from(valid_effects(mask)));
    }
}
#[test]
fn automatic_cadence_ignores_delivery_delay_and_wall_change() {
    assert_eq!(next_repetition(20_000,10_000,90_000,10_500,0,2_000_000_000,0),Some((91_500,12_000,0)));
    assert_eq!(next_repetition(20_000,10_000,90_000,16_000,0,2_000_000_000,0),Some((92_000,18_000,0)));
}
#[test]
fn reboot_skips_missed_intervals() {
    assert_eq!(next_repetition(20_000,99_000,26_500,10,1,2_000_000_000,0),Some((28_000,1_510,0)));
}
#[test]
fn fractional_milliseconds_do_not_accumulate_rounding() {
    let duration = 1_000_250_000;
    let mut elapsed = 1001;
    let mut rounding = 750_000;
    for n in 2..=1000 {
        let (_, next, error) = next_repetition(elapsed,elapsed,elapsed,elapsed,0,duration,rounding).unwrap();
        let expected = (n * duration + 999_999) / 1_000_000;
        assert_eq!(next,expected);
        assert_eq!(error,expected * 1_000_000 - n * duration);
        elapsed=next;
        rounding=error;
    }
}
#[test]
fn rejects_early_unknown_invalid_and_overflow() {
    assert_eq!(next_repetition(20_000,10_000,90_000,9_999,0,2_000_000_000,0),None);
    for continuity in [-1,2,3] {
        assert_eq!(next_repetition(20_000,10_000,90_000,10_000,continuity,2_000_000_000,0),None);
    }
    for rounding in [-1,1_000_000] {
        assert_eq!(next_repetition(20_000,10_000,90_000,10_000,0,2_000_000_000,rounding),None);
    }
    assert_eq!(next_repetition(20_000,10_000,90_000,10_000,0,0,0),None);
    assert_eq!(next_repetition(20_000,10_000,i64::MAX,10_000,0,2_000_000_000,0),None);
    assert_eq!(next_repetition(20_000,i64::MAX,90_000,i64::MAX,0,2_000_000_000,0),None);
}
#[test]
fn primitive_jni_contract() {
    let next=Java_cc0_temporalfractions_a0he7vjet48_TimerEffectsNative_next;
    for (field,expected) in [(0,91_500),(1,12_000),(2,0),(3,i64::MIN)] {
        assert_eq!(next(null_mut(),null_mut(),20_000,10_000,90_000,10_500,0,2_000_000_000,0,field),expected);
    }
    assert_eq!(next(null_mut(),null_mut(),20_000,10_000,90_000,10_500,2,2_000_000_000,0,0),i64::MIN);
}
