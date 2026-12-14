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
