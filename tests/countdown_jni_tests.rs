#[path = "../native/countdown_jni.rs"]
mod jni;
use std::ptr::null_mut;

fn evaluate(state: i32, permitted: i32, event: i32, delivered: i64, field: i32) -> i64 {
    jni::Java_cc0_temporalfractions_a0he7vjet48_CountdownNative_evaluate(
        null_mut(), null_mut(), 110_000, 20_000, 1, state,
        999_000, 15_000, 0, permitted, event, delivered, field)
}

#[test]
fn primitive_jni_schedule_contract() {
    assert_eq!(evaluate(0, 1, 2, 1, 0), 5);
    assert_eq!(evaluate(0, 1, 2, 1, 1), 1_004_000);
    assert_eq!(evaluate(0, 1, 2, 1, 2), 20_000);
    assert_eq!(evaluate(0, 1, 2, 1, 3), 2);
    assert_eq!(evaluate(0, 1, 2, 1, 4), 1_004_000);
    assert_eq!(evaluate(0, 1, 2, 2, 0), 0);
}
#[test]
fn primitive_jni_permission_contract() {
    assert_eq!(evaluate(0, 0, 0, -1, 0), 2);
    assert_eq!(evaluate(0, 0, 0, -1, 2), 20_000);
    assert_eq!(evaluate(1, 1, 2, 1, 0), 0);
    assert_eq!(evaluate(1, 1, 1, -1, 0), 5);
    assert_eq!(evaluate(0, 1, 0, -1, 99), i64::MIN);
}
#[test]
fn primitive_jni_remaining_contract() {
    let remaining = jni::Java_cc0_temporalfractions_a0he7vjet48_CountdownNative_remaining;
    assert_eq!(remaining(null_mut(), null_mut(), 110_000, 20_000, 999_000, 15_000, 0), 5_000);
    assert_eq!(remaining(null_mut(), null_mut(), 110_000, 20_000, 105_000, 10, 1), 5_000);
    assert_eq!(remaining(null_mut(), null_mut(), 110_000, 20_000, 105_000, 10, 2), i64::MIN);
}
