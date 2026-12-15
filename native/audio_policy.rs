use std::ffi::c_void;
pub fn allowed_type(device: i32) -> bool {
    matches!(device, 3 | 4 | 7 | 8 | 11 | 12 | 22 | 23 | 26 | 27 | 30)
}
pub fn allowed_routes(api: i32, count: i32, allowed: i32) -> bool {
    api >= 36 && count > 0 && count == allowed
}
pub fn current(generation: i64, token: i64, active: bool) -> bool {
    active && generation == token
}
pub fn preview_allowed(active: bool, run: i64) -> bool {
    !active || run <= 0
}
pub fn focus_interrupt(change: i32) -> bool {
    matches!(change, -1 | -2)
}
pub fn route_step(verified: bool, seeking: bool, eligible: bool, timed_out: bool) -> i32 {
    if verified { return if eligible { 3 } else { 2 }; }
    if seeking { return if !eligible || timed_out { 2 } else { 0 }; }
    if timed_out { return 2; }
    if eligible { 1 } else { 0 }
}
pub fn drain_frames(primer: i64, content: i64, channels: i32) -> i64 {
    if primer < 0 || content < 0 || !(1..=2).contains(&channels) { return -1; }
    let Some(total) = primer.checked_add(content) else { return -1; };
    let channels = i64::from(channels);
    total / channels + if total % channels != 0 { 1 } else { 0 }
}
#[no_mangle]
pub extern "system" fn Java_cc0_temporalfractions_a0he7vjet48_AudioPolicyNative_allowedType(_env: *mut c_void, _obj: *mut c_void, device: i32) -> u8 { u8::from(allowed_type(device)) }
#[no_mangle]
pub extern "system" fn Java_cc0_temporalfractions_a0he7vjet48_AudioPolicyNative_allowedRoutes(_env: *mut c_void, _obj: *mut c_void, api: i32, count: i32, allowed: i32) -> u8 { u8::from(allowed_routes(api, count, allowed)) }
#[no_mangle]
pub extern "system" fn Java_cc0_temporalfractions_a0he7vjet48_AudioPolicyNative_current(_env: *mut c_void, _obj: *mut c_void, generation: i64, token: i64, active: u8) -> u8 { u8::from(current(generation, token, active != 0)) }
#[no_mangle]
pub extern "system" fn Java_cc0_temporalfractions_a0he7vjet48_AudioPolicyNative_previewAllowed(_env: *mut c_void, _obj: *mut c_void, active: u8, run: i64) -> u8 { u8::from(preview_allowed(active != 0, run)) }
#[no_mangle]
pub extern "system" fn Java_cc0_temporalfractions_a0he7vjet48_AudioPolicyNative_focusInterrupt(_env: *mut c_void, _obj: *mut c_void, change: i32) -> u8 { u8::from(focus_interrupt(change)) }
#[no_mangle]
pub extern "system" fn Java_cc0_temporalfractions_a0he7vjet48_AudioPolicyNative_routeStep(_env: *mut c_void, _obj: *mut c_void, verified: u8, seeking: u8, eligible: u8, timed_out: u8) -> i32 { route_step(verified != 0, seeking != 0, eligible != 0, timed_out != 0) }
#[no_mangle]
pub extern "system" fn Java_cc0_temporalfractions_a0he7vjet48_AudioPolicyNative_drainFrames(_env: *mut c_void, _obj: *mut c_void, primer: i64, content: i64, channels: i32) -> i64 { drain_frames(primer, content, channels) }

pub fn may_take_playback(isolated: bool, occupied: bool, owner_isolated: bool) -> bool {
    !occupied || !isolated || owner_isolated
}
pub fn terminal_state(completed: bool, stopped: bool, blocked: bool, failed: bool) -> i32 {
    if completed { 0 } else if stopped { 1 } else if blocked { 2 } else if failed { 3 } else { 4 }
}
#[no_mangle]
pub extern "system" fn Java_cc0_temporalfractions_a0he7vjet48_AudioPolicyNative_mayTakePlayback(_env: *mut c_void, _obj: *mut c_void, isolated: u8, occupied: u8, owner_isolated: u8) -> u8 {
    u8::from(may_take_playback(isolated != 0, occupied != 0, owner_isolated != 0))
}
#[no_mangle]
pub extern "system" fn Java_cc0_temporalfractions_a0he7vjet48_AudioPolicyNative_terminalState(_env: *mut c_void, _obj: *mut c_void, completed: u8, stopped: u8, blocked: u8, failed: u8) -> i32 {
    terminal_state(completed != 0, stopped != 0, blocked != 0, failed != 0)
}

pub fn same_session(instance_hi: i64, instance_lo: i64, other_hi: i64, other_lo: i64,
    generation: i64, other_generation: i64, active: bool) -> bool {
    instance_hi == other_hi && instance_lo == other_lo && current(generation, other_generation, active)
}
#[no_mangle]
pub extern "system" fn Java_cc0_temporalfractions_a0he7vjet48_AudioPolicyNative_sameSession(
    _env: *mut c_void, _obj: *mut c_void, instance_hi: i64, instance_lo: i64, other_hi: i64, other_lo: i64,
    generation: i64, other_generation: i64, active: u8
) -> u8 {
    u8::from(same_session(instance_hi, instance_lo, other_hi, other_lo, generation, other_generation, active != 0))
}

pub fn preparation_deadline(now: i64, budget: i64) -> i64 {
    if now < 0 || budget <= 0 { return -1; }
    now.checked_add(budget).unwrap_or(-1)
}
// 0 = pending, 1 = accept, 2 = timeout, 3 = canceled/invalid.
pub fn preparation_state(now: i64, deadline: i64, canceled: bool, ready: bool) -> i32 {
    if canceled || now < 0 || deadline < 0 { 3 }
    else if now >= deadline { 2 }
    else if ready { 1 }
    else { 0 }
}
#[no_mangle]
pub extern "system" fn Java_cc0_temporalfractions_a0he7vjet48_AudioPolicyNative_preparationDeadline(
    _env: *mut c_void, _obj: *mut c_void, now: i64, budget: i64
) -> i64 { preparation_deadline(now, budget) }
#[no_mangle]
pub extern "system" fn Java_cc0_temporalfractions_a0he7vjet48_AudioPolicyNative_preparationState(
    _env: *mut c_void, _obj: *mut c_void, now: i64, deadline: i64, canceled: u8, ready: u8
) -> i32 { preparation_state(now, deadline, canceled != 0, ready != 0) }

// Startup only: a previous process cannot still own a fired or playing run.
// Fired also represents preparation before the backend is ready.
// 0 = preserve, 1 = abandoned before playing, 2 = abandoned while playing.
pub fn abandoned_playback(fired: bool, playing: bool) -> i32 {
    match (fired, playing) {
        (true, false) => 1,
        (false, true) => 2,
        _ => 0,
    }
}
#[no_mangle]
pub extern "system" fn Java_cc0_temporalfractions_a0he7vjet48_AudioPolicyNative_abandonedPlayback(
    _env: *mut c_void, _obj: *mut c_void, fired: u8, playing: u8
) -> i32 { abandoned_playback(fired != 0, playing != 0) }
