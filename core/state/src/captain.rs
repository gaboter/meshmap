use meshmap_proto::{PlayerId, Stamp};

/// Столько секунд без новостей, и капитан считается пропавшим.
pub(crate) const SILENCE_SECS: u32 = 15 * 60;

pub(crate) struct Member {
    pub id: PlayerId,
    pub joined: Stamp,
    pub last_heard: Stamp,
}

/// Капитан тот, кто раньше всех вошёл в отряд, из тех, кто сейчас на связи.
///
/// Если не слышно больше половины отряда, значит, отбились мы сами: права никому не переходят.
pub(crate) fn elect(members: &[Member], now: Stamp) -> Option<PlayerId> {
    let on_air = |member: &&Member| now.since(member.last_heard) <= SILENCE_SECS;
    let hears_the_squad = members.iter().filter(on_air).count() * 2 >= members.len();
    members
        .iter()
        .filter(|member| !hears_the_squad || on_air(member))
        .min_by_key(|member| (member.joined, member.id))
        .map(|member| member.id)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn member(id: u32, last_heard: u32) -> Member {
        Member { id: PlayerId(id), joined: Stamp::from_secs(id), last_heard: Stamp::from_secs(last_heard) }
    }

    const NOW: Stamp = Stamp::MAX;

    fn fresh() -> u32 {
        NOW.secs() - 10
    }

    #[test]
    fn first_to_join_leads() {
        assert_eq!(elect(&[member(2, fresh()), member(1, fresh())], NOW), Some(PlayerId(1)));
    }

    #[test]
    fn rights_pass_on_when_captain_disappears() {
        let squad = [member(1, 0), member(2, fresh()), member(3, fresh())];
        assert_eq!(elect(&squad, NOW), Some(PlayerId(2)));
    }

    #[test]
    fn stray_player_does_not_promote_himself() {
        let squad = [member(1, 0), member(2, 0), member(3, fresh())];
        assert_eq!(elect(&squad, NOW), Some(PlayerId(1)));
    }
}
