#[path = "../native/audio_policy.rs"]
mod audio_policy;
use audio_policy::*;
#[test]
fn routing_allowlist_is_unchanged_and_fail_closed() {
    for t in -1..=34 { assert_eq!(allowed_type(t), [3,4,7,8,11,12,22,23,26,27,30].contains(&t)); }
    assert!(!allowed_routes(35, 1, 1));
    assert!(!allowed_routes(36, 0, 0));
    assert!(!allowed_routes(36, 2, 1));
    assert!(allowed_routes(36, 2, 2));
}
#[test]
fn route_authorization_waits_for_seek_and_rejects_loss() {
    assert_eq!(route_step(false,false,false,false),0);
    assert_eq!(route_step(false,false,true,false),1);
    assert_eq!(route_step(false,true,true,false),0);
    assert_eq!(route_step(false,true,false,false),2);
    assert_eq!(route_step(false,true,true,true),2);
    assert_eq!(route_step(false,false,false,true),2);
    assert_eq!(route_step(true,false,true,false),3);
    assert_eq!(route_step(true,false,false,false),2);
}
#[test]
fn generations_focus_and_preview() {
    assert!(current(7,7,true));
    assert!(!current(8,7,true));
    assert!(!current(7,7,false));
    assert!(!preview_allowed(true,9));
    assert!(preview_allowed(true,-1));
    assert!(preview_allowed(false,9));
    assert!(focus_interrupt(-1));
    assert!(focus_interrupt(-2));
    assert!(!focus_interrupt(-3));
    assert!(!focus_interrupt(1));
}
#[test]
fn drain_includes_priming_and_partial_frames() {
    assert_eq!(drain_frames(2048,8192,2),5120);
    assert_eq!(drain_frames(1024,4096,1),5120);
    assert_eq!(drain_frames(3,4,2),4);
    assert_eq!(drain_frames(0,0,2),0);
    assert_eq!(drain_frames(i64::MAX,1,1),-1);
    assert_eq!(drain_frames(-1,5,1),-1);
    assert_eq!(drain_frames(1,1,0),-1);
}

#[test]
fn production_priority_and_terminal_states() {
    assert!(!may_take_playback(true, true, false));
    assert!(may_take_playback(false, true, true));
    assert!(may_take_playback(true, false, false));
    assert!(may_take_playback(true, true, true));
    assert_eq!(terminal_state(true,false,false,false),0);
    assert_eq!(terminal_state(false,true,false,false),1);
    assert_eq!(terminal_state(false,false,true,false),2);
    assert_eq!(terminal_state(false,false,false,true),3);
    assert_eq!(terminal_state(false,false,false,false),4);
}

#[test]
fn stop_identity_includes_both_uuid_halves_and_generation() {
    assert!(same_session(5,7,5,7,2,2,true));
    assert!(!same_session(5,7,6,7,2,2,true));
    assert!(!same_session(5,7,5,8,2,2,true));
    assert!(!same_session(5,7,5,7,3,2,true));
    assert!(!same_session(5,7,5,7,2,2,false));
}

#[test]
fn preparation_expiry_and_cancel_take_precedence_over_ready() {
    let deadline = preparation_deadline(1000, 15000);
    assert_eq!(deadline, 16000);
    assert_eq!(preparation_state(15999,deadline,false,false),0);
    assert_eq!(preparation_state(15999,deadline,false,true),1);
    assert_eq!(preparation_state(16000,deadline,false,true),2);
    assert_eq!(preparation_state(17000,deadline,true,true),3);
    assert_eq!(preparation_state(0,-1,false,true),3);
    assert_eq!(preparation_deadline(i64::MAX,1),-1);
    assert_eq!(preparation_deadline(0,0),-1);
}

#[test]
fn startup_recovers_only_abandoned_playback() {
    assert_eq!(abandoned_playback(true,false),1);
    assert_eq!(abandoned_playback(false,true),2);
    assert_eq!(abandoned_playback(false,false),0);
    assert_eq!(abandoned_playback(true,true),0);
}
