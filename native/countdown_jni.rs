// Primitive-only JNI ABI; neither JVM pointer is dereferenced.
mod countdown_reconciliation;
mod audio_policy;
mod timer_effects;
use countdown_reconciliation::*;
use std::ffi::c_void;

fn decode_clock(wall: i64, elapsed: i64, continuity: i32) -> Option<Clock> {
    let continuity = match continuity {
        0 => Continuity::SameBoot,
        1 => Continuity::NewBoot,
        2 => Continuity::Unknown,
        _ => return None,
    };
    Some(Clock { wall_ms: wall, elapsed_ms: elapsed, continuity })
}

#[no_mangle]
pub extern "system" fn Java_cc0_temporalfractions_a0he7vjet48_CountdownNative_evaluate(
    _env: *mut c_void, _object: *mut c_void,
    prior_wall: i64, prior_elapsed: i64, generation: i64, state: i32,
    wall: i64, elapsed: i64, continuity: i32, permitted: i32,
    event: i32, delivered_generation: i64, field: i32,
) -> i64 {
    let Some(clock) = decode_clock(wall, elapsed, continuity) else { return i64::MIN };
    let state = match state {
        0 => State::Armed,
        1 => State::AwaitingPermission,
        _ => return i64::MIN,
    };
    let event = match event {
        0 => Event::Reconcile,
        1 => Event::PermissionGranted,
        2 => Event::Alarm { generation: delivered_generation },
        _ => return i64::MIN,
    };
    let prior = Deadline { wall_ms: prior_wall, elapsed_ms: prior_elapsed, generation, state };
    let Ok(decision) = reconcile(prior, clock, permitted == 1, event) else { return i64::MIN };
    let (code, next, trigger) = match decision {
        Decision::IgnoreStale => (0, None, 0),
        Decision::DeferUnknownBoot => (1, None, 0),
        Decision::AwaitPermission { deadline } => (2, Some(deadline), 0),
        Decision::Missed { reason: MissReason::Reboot } => (3, None, 0),
        Decision::Missed { reason: MissReason::PermissionUnavailable } => (4, None, 0),
        Decision::Schedule { deadline, alarm_wall_ms } => (5, Some(deadline), alarm_wall_ms),
        Decision::Fire => (6, None, 0),
    };
    match field {
        0 => code,
        1 => next.map_or(i64::MIN, |d| d.wall_ms),
        2 => next.map_or(i64::MIN, |d| d.elapsed_ms),
        3 => next.map_or(i64::MIN, |d| d.generation),
        4 if code == 5 => trigger,
        _ => i64::MIN,
    }
}

#[no_mangle]
pub extern "system" fn Java_cc0_temporalfractions_a0he7vjet48_CountdownNative_remaining(
    _env: *mut c_void, _object: *mut c_void,
    prior_wall: i64, prior_elapsed: i64, wall: i64, elapsed: i64, continuity: i32,
) -> i64 {
    let Some(clock) = decode_clock(wall, elapsed, continuity) else { return i64::MIN };
    let prior = Deadline { wall_ms: prior_wall, elapsed_ms: prior_elapsed, generation: 1, state: State::Armed };
    remaining_ms(prior, clock).ok().flatten().unwrap_or(i64::MIN)
}
