#[path = "../native/countdown_reconciliation.rs"]
mod countdown_reconciliation;

#[cfg(test)]
mod tests {
    use super::countdown_reconciliation::*;
    fn prior() -> Deadline {
        Deadline { wall_ms: 110_000, elapsed_ms: 20_000, generation: 1, state: State::Armed }
    }
    fn clock(wall_ms: i64, elapsed_ms: i64, continuity: Continuity) -> Clock {
        Clock { wall_ms, elapsed_ms, continuity }
    }
    fn schedule(decision: Decision) -> (Deadline, i64) {
        match decision {
            Decision::Schedule { deadline, alarm_wall_ms } => (deadline, alarm_wall_ms),
            other => panic!("expected schedule, got {:?}", other),
        }
    }
    #[test]
    fn civil_clock_changes_keep_monotonic_deadline() {
        for wall in [10_000, 105_000, 1_000_000] {
            let (next, trigger) = schedule(reconcile(prior(), clock(wall, 15_000, Continuity::SameBoot), true, Event::Reconcile).unwrap());
            assert_eq!(next.elapsed_ms, 20_000);
            assert_eq!(next.wall_ms, wall + 5_000);
            assert_eq!(trigger, wall + 5_000);
            assert_eq!(next.generation, 2);
        }
    }
    #[test]
    fn premature_callback_rearms_and_old_generation_is_rejected() {
        let current = clock(1_000_000, 19_999, Continuity::SameBoot);
        let (next, trigger) = schedule(reconcile(prior(), current, true, Event::Alarm { generation: 1 }).unwrap());
        assert_eq!(trigger, 1_000_001);
        assert_eq!(reconcile(next, current, true, Event::Alarm { generation: 1 }), Ok(Decision::IgnoreStale));
        assert_eq!(reconcile(next, clock(1_000_001, 20_000, Continuity::SameBoot), true, Event::Alarm { generation: 2 }), Ok(Decision::Fire));
    }
    #[test]
    fn same_boot_due_reconcile_preserves_deadline_and_schedules_now() {
        let (next, trigger) = schedule(reconcile(prior(), clock(999_000, 21_000, Continuity::SameBoot), true, Event::Reconcile).unwrap());
        assert_eq!(next.elapsed_ms, 20_000);
        assert_eq!(next.wall_ms, 998_000);
        assert_eq!(trigger, 999_000);
    }
    #[test]
    fn repeated_reboots_use_wall_deadline_without_old_elapsed_epoch() {
        let (first, _) = schedule(reconcile(prior(), clock(103_000, 50, Continuity::NewBoot), true, Event::Reconcile).unwrap());
        assert_eq!(first.elapsed_ms, 7_050);
        let (second, _) = schedule(reconcile(first, clock(106_000, 10, Continuity::NewBoot), true, Event::Reconcile).unwrap());
        assert_eq!(second.elapsed_ms, 4_010);
        assert_eq!(second.wall_ms, 110_000);
        let (third, _) = schedule(reconcile(second, clock(800_000, 1_010, Continuity::SameBoot), true, Event::Reconcile).unwrap());
        assert_eq!(third.elapsed_ms, 4_010);
        assert_eq!(third.wall_ms, 803_000);
    }
    #[test]
    fn expired_after_reboot_is_missed_even_for_callback() {
        assert_eq!(reconcile(prior(), clock(110_000, 1, Continuity::NewBoot), true, Event::Alarm { generation: 1 }), Ok(Decision::Missed { reason: MissReason::Reboot }));
    }
    #[test]
    fn permission_recovery_preserves_remaining_time() {
        let current = clock(106_000, 16_000, Continuity::SameBoot);
        let waiting = match reconcile(prior(), current, false, Event::Reconcile).unwrap() {
            Decision::AwaitPermission { deadline } => deadline,
            other => panic!("expected permission wait, got {:?}", other),
        };
        assert_eq!(waiting.state, State::AwaitingPermission);
        assert_eq!(waiting.elapsed_ms, 20_000);
        assert_eq!(reconcile(waiting, current, true, Event::Alarm { generation: waiting.generation }), Ok(Decision::IgnoreStale));
        let (next, trigger) = schedule(reconcile(waiting, clock(200_000, 18_000, Continuity::SameBoot), true, Event::PermissionGranted).unwrap());
        assert_eq!(next.state, State::Armed);
        assert_eq!(next.elapsed_ms, 20_000);
        assert_eq!(trigger, 202_000);
        for state in [State::Armed, State::AwaitingPermission] {
            assert_eq!(reconcile(Deadline { state, ..prior() }, clock(112_000, 22_000, Continuity::SameBoot), true, Event::PermissionGranted), Ok(Decision::Missed { reason: MissReason::PermissionUnavailable }));
        }
    }
    #[test]
    fn absent_permission_when_due_is_missed() {
        assert_eq!(reconcile(prior(), clock(110_000, 20_000, Continuity::SameBoot), false, Event::Reconcile), Ok(Decision::Missed { reason: MissReason::PermissionUnavailable }));
    }
    #[test]
    fn unknown_boot_is_not_guessed() {
        assert_eq!(reconcile(prior(), clock(999_000, 99_000, Continuity::Unknown), true, Event::Alarm { generation: 1 }), Ok(Decision::DeferUnknownBoot));
    }
    #[test]
    fn invalid_inputs_and_overflow_fail_closed() {
        assert_eq!(reconcile(prior(), clock(0, -1, Continuity::SameBoot), true, Event::Reconcile), Err(DeadlineError::InvalidInput));
        assert_eq!(reconcile(prior(), clock(i64::MAX, 15_000, Continuity::SameBoot), true, Event::Reconcile), Err(DeadlineError::Overflow));
        assert_eq!(reconcile(Deadline { generation: i64::MAX, ..prior() }, clock(105_000, 15_000, Continuity::SameBoot), true, Event::Reconcile), Err(DeadlineError::Overflow));
    }
}
