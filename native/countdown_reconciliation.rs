#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Continuity { SameBoot, NewBoot, Unknown }
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum State { Armed, AwaitingPermission }
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Event { Reconcile, PermissionGranted, Alarm { generation: i64 } }
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Deadline {
    pub wall_ms: i64,
    pub elapsed_ms: i64,
    pub generation: i64,
    pub state: State,
}
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Clock {
    pub wall_ms: i64,
    pub elapsed_ms: i64,
    pub continuity: Continuity,
}
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum MissReason { Reboot, PermissionUnavailable }
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Decision {
    IgnoreStale,
    DeferUnknownBoot,
    AwaitPermission { deadline: Deadline },
    Missed { reason: MissReason },
    Schedule { deadline: Deadline, alarm_wall_ms: i64 },
    Fire,
}
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DeadlineError { InvalidInput, Overflow }
pub fn remaining_ms(prior: Deadline, clock: Clock) -> Result<Option<i64>, DeadlineError> {
    if prior.elapsed_ms < 0 || clock.elapsed_ms < 0 || prior.generation <= 0 {
        return Err(DeadlineError::InvalidInput);
    }
    match clock.continuity {
        Continuity::SameBoot => prior.elapsed_ms.checked_sub(clock.elapsed_ms),
        Continuity::NewBoot => prior.wall_ms.checked_sub(clock.wall_ms),
        Continuity::Unknown => return Ok(None),
    }.map(Some).ok_or(DeadlineError::Overflow)
}
pub fn reconcile(
    prior: Deadline,
    clock: Clock,
    permitted: bool,
    event: Event,
) -> Result<Decision, DeadlineError> {
    if prior.elapsed_ms < 0 || clock.elapsed_ms < 0 || prior.generation <= 0 {
        return Err(DeadlineError::InvalidInput);
    }
    if let Event::Alarm { generation } = event {
        if prior.generation != generation || prior.state != State::Armed {
            return Ok(Decision::IgnoreStale);
        }
    }
    let remaining = match remaining_ms(prior, clock)? {
        Some(ms) => ms,
        None => return Ok(Decision::DeferUnknownBoot),
    };
    if remaining <= 0 {
        if clock.continuity == Continuity::NewBoot {
            return Ok(Decision::Missed { reason: MissReason::Reboot });
        }
        if !permitted || prior.state == State::AwaitingPermission || event == Event::PermissionGranted {
            return Ok(Decision::Missed { reason: MissReason::PermissionUnavailable });
        }
        if matches!(event, Event::Alarm { .. }) {
            return Ok(Decision::Fire);
        }
    }
    let elapsed_ms = clock.elapsed_ms.checked_add(remaining).ok_or(DeadlineError::Overflow)?;
    let wall_ms = clock.wall_ms.checked_add(remaining).ok_or(DeadlineError::Overflow)?;
    let generation = prior.generation.checked_add(1).ok_or(DeadlineError::Overflow)?;
    let state = if permitted { State::Armed } else { State::AwaitingPermission };
    let deadline = Deadline { wall_ms, elapsed_ms, generation, state };
    if !permitted {
        return Ok(Decision::AwaitPermission { deadline });
    }
    Ok(Decision::Schedule { deadline, alarm_wall_ms: wall_ms.max(clock.wall_ms) })
}
