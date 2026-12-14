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
