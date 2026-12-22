use std::ffi::c_void;
const AUDIO: i32 = 1;
const VIBRATION: i32 = 2;
const NOTIFICATION: i32 = 4;
const REPEAT: i32 = 8;
const NS_PER_MS: i128 = 1_000_000;
pub fn valid_effects(mask: i32) -> bool {
    let effects = AUDIO | VIBRATION | NOTIFICATION;
    mask & !(effects | REPEAT) == 0 && mask & effects != 0 &&
        (mask & REPEAT == 0 || mask & NOTIFICATION != 0)
}
pub fn next_repetition(prior_wall: i64, prior_elapsed: i64, wall: i64, elapsed: i64,
    continuity: i32, duration_ns: i64, rounding_ns: i64) -> Option<(i64, i64, i64)> {
    if duration_ns < 1_000_000_000 || !(0..1_000_000).contains(&rounding_ns) ||
        elapsed < 0 || prior_elapsed < 0 { return None; }
    let remaining_ms = match continuity {
        0 => i128::from(prior_elapsed) - i128::from(elapsed),
        1 => i128::from(prior_wall) - i128::from(wall),
        _ => return None,
    };
    if remaining_ms > 0 { return None; }
    let prior_exact = remaining_ms * NS_PER_MS - i128::from(rounding_ns);
    let interval = i128::from(duration_ns);
    let steps = (-prior_exact) / interval + 1;
    let next_exact = prior_exact + steps * interval;
    let delay = (next_exact + NS_PER_MS - 1) / NS_PER_MS;
    let rounding = delay * NS_PER_MS - next_exact;
    let delay = i64::try_from(delay).ok()?;
    Some((wall.checked_add(delay)?, elapsed.checked_add(delay)?, i64::try_from(rounding).ok()?))
}
#[no_mangle]
pub extern "system" fn Java_cc0_temporalfractions_a0he7vjet48_TimerEffectsNative_valid(
    _env: *mut c_void, _obj: *mut c_void, mask: i32) -> u8 { u8::from(valid_effects(mask)) }
#[no_mangle]
pub extern "system" fn Java_cc0_temporalfractions_a0he7vjet48_TimerEffectsNative_next(
    _env: *mut c_void, _obj: *mut c_void, prior_wall: i64, prior_elapsed: i64, wall: i64,
    elapsed: i64, continuity: i32, duration_ns: i64, rounding_ns: i64, field: i32) -> i64 {
    let Some((next_wall, next_elapsed, rounding)) =
        next_repetition(prior_wall, prior_elapsed, wall, elapsed, continuity, duration_ns, rounding_ns)
        else { return i64::MIN; };
    match field { 0 => next_wall, 1 => next_elapsed, 2 => rounding, _ => i64::MIN }
}
