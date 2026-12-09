#[cfg(test)]
#[path = "support/c2.rs"]
mod c2;

#[cfg(test)]
mod checks {
    use super::c2;
    use fga_capture::ParsedResponse;
    use fga_capture::friend_fields::{DIAGNOSTIC_LIMIT, diagnostic_bytes};
    use fga_capture::legacy::{
        DropReason, LegacyFolder, LegacyRoot, folder_without_summary, legacy_root,
    };
    use fga_capture::merge::{Merge, MergeFailure, merge};
    use fga_capture::meter::EXTRACT_LIMIT;
    use fga_capture::roster::{
        FriendInput, FriendRoster, ReadRoster, RosterFailure, RosterUpdate, read_friends,
        read_friends_file, read_friends_with_cap, update,
    };
    use fga_capture::state::{
        AccountState, READ_LIMIT, ReadOptions, ReadState, STATE_CAP, STATE_FILE, read_state,
        read_state_file, read_state_with, takes_fast_path, temp_path, write_state_file,
    };
    use fga_capture::{Options, parse_response_with};
    use std::sync::Arc;

    fn small_state() -> Arc<AccountState> {
        Arc::new(AccountState::new(
            vec![(
                Arc::new(b"userGame".to_vec()),
                Arc::new(br#"[{"userId":"7001","name":"A"}]"#.to_vec()),
            )],
            Arc::new(b"[]".to_vec()),
            None,
            1,
            1,
        ))
    }

    fn item_update() -> ParsedResponse {
        fga_capture::parse_response(
            "item/use",
            br#"{"cache":{"updated":{"userItem":[{"userId":"7001","itemId":100,"num":3}]}}}"#,
            None,
        )
        .unwrap()
    }

    #[test]
    fn a_merge_whose_tables_and_held_baseline_pass_the_cap_is_dropped_as_too_large() {
        let previous = small_state();
        let parsed = item_update();
        let added = br#"[{"userId":"7001","itemId":100,"num":3}]"#.len();
        let table = previous.table_bytes() + added;
        let fits = merge(Some(&previous), &parsed, "item/use", 2, STATE_CAP - table);
        assert!(matches!(fits.result, Merge::Changed(_)));
        let over = merge(
            Some(&previous),
            &parsed,
            "item/use",
            2,
            STATE_CAP - table + 1,
        );
        assert_eq!(over.result, Merge::Failure(MergeFailure::TooLarge));
        let unchanged = merge(
            Some(&previous),
            &ParsedResponse {
                sections: None,
                ..parsed
            },
            "item/use",
            2,
            usize::MAX,
        );
        assert_eq!(unchanged.result, Merge::Unchanged);
    }

    fn big_state_file(table_text: usize) -> Vec<u8> {
        let padding = table_text - br#"[{"pad":""}]"#.len();
        let mut out = br#"{"tables":{"userGame":[{"userId":"7001"}],"userSvt":[{"pad":""#.to_vec();
        out.resize(out.len() + padding, b'x');
        out.extend_from_slice(br#""}]},"loginResponse":[],"snapshotTime":1,"lastUpdateTime":1}"#);
        out
    }

    #[test]
    fn a_state_file_over_the_cap_is_not_opened_and_one_at_the_cap_is() {
        let user_game = br#"[{"userId":"7001"}]"#.len();
        let at_cap = big_state_file(STATE_CAP - user_game);
        let exact = ReadOptions {
            exact: true,
            ..ReadOptions::default()
        };
        assert!(takes_fast_path(&at_cap));
        assert!(matches!(read_state(&at_cap), ReadState::Loaded(_)));
        assert!(matches!(
            read_state_with(&at_cap, exact),
            ReadState::Loaded(_)
        ));
        let over = big_state_file(STATE_CAP - user_game + 1);
        assert_eq!(read_state(&over), ReadState::TooLarge);
        assert_eq!(read_state_with(&over, exact), ReadState::TooLarge);
    }

    #[test]
    fn a_file_over_the_read_limit_is_too_large_and_is_neither_deleted_nor_listed() {
        let dir = c2::temp_dir("cap");
        let root = dir.join(STATE_FILE);
        std::fs::File::create(&root)
            .unwrap()
            .set_len(READ_LIMIT + 1)
            .unwrap();
        assert_eq!(read_state_file(&root), ReadState::TooLarge);
        assert_eq!(legacy_root(&root), LegacyRoot::Keep);
        assert!(root.is_file());
        let folder = dir.join("accounts").join("7001");
        std::fs::create_dir_all(&folder).unwrap();
        std::fs::File::create(folder.join(STATE_FILE))
            .unwrap()
            .set_len(READ_LIMIT + 1)
            .unwrap();
        assert_eq!(
            folder_without_summary(&folder, "7001", 0),
            LegacyFolder::Drop(DropReason::TooLarge)
        );
        assert!(folder.join(STATE_FILE).is_file());
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn bytes_over_the_read_limit_are_too_large_on_both_paths() {
        let bytes = br#"{"tables":{},"loginResponse":[],"snapshotTime":1,"lastUpdateTime":2}"#;
        for exact in [false, true] {
            let fits = ReadOptions {
                read_limit: bytes.len() as u64,
                exact,
                ..ReadOptions::default()
            };
            assert!(matches!(read_state_with(bytes, fits), ReadState::Loaded(_)));
            let short = ReadOptions {
                read_limit: bytes.len() as u64 - 1,
                ..fits
            };
            assert_eq!(read_state_with(bytes, short), ReadState::TooLarge);
        }
    }

    #[test]
    fn an_unreadable_root_file_is_deleted_but_a_missing_one_is_not_a_file() {
        let dir = c2::temp_dir("root");
        let root = dir.join(STATE_FILE);
        assert_eq!(legacy_root(&root), LegacyRoot::NotAFile);
        std::fs::write(&root, b"{broken").unwrap();
        assert_eq!(legacy_root(&root), LegacyRoot::Delete);
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn writing_goes_through_one_temp_file_and_replaces_the_old_file() {
        let dir = c2::temp_dir("write");
        let target = dir.join("accounts").join("7001").join(STATE_FILE);
        let state = small_state();
        write_state_file(&target, &state).unwrap();
        assert_eq!(std::fs::read(&target).unwrap(), state.to_bytes().unwrap());
        let next = state.with_tables(state.tables().to_vec(), 99);
        write_state_file(&target, &next).unwrap();
        assert_eq!(std::fs::read(&target).unwrap(), next.to_bytes().unwrap());
        assert!(!temp_path(&target).exists());
        let blocked = dir.join("blocked").join(STATE_FILE);
        std::fs::create_dir_all(&blocked).unwrap();
        std::fs::write(blocked.join("keep"), b"x").unwrap();
        assert!(write_state_file(&blocked, &state).is_err());
        assert!(blocked.join("keep").is_file());
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn states_and_parsed_responses_can_be_shared_between_threads() {
        fn shared<T: Send + Sync>() {}
        shared::<AccountState>();
        shared::<Arc<AccountState>>();
        shared::<ParsedResponse>();
        shared::<Merge>();
    }

    fn friend_top() -> ParsedResponse {
        let body = br#"{"cache":{"updated":{"otherUserGame":[{"userId":"11","userName":"A","userSvtLeaderHash":[{"supportDeckId":1,"classId":1,"svtId":500}]}]},"serverTime":5}}"#;
        fga_capture::parse_response("friend/top", body, None).unwrap()
    }

    #[test]
    fn a_roster_update_whose_roster_and_held_bytes_pass_the_cap_is_dropped_as_too_large() {
        let parsed = friend_top();
        let RosterUpdate::Changed(changed) = update(None, &parsed, 1, true, 0) else {
            panic!("the friend list did not make a roster");
        };
        let held = changed.held_bytes;
        assert_eq!(held, changed.roster.to_bytes().unwrap().len());
        assert!(matches!(
            update(None, &parsed, 1, true, STATE_CAP - held),
            RosterUpdate::Changed(_)
        ));
        assert_eq!(
            update(None, &parsed, 1, true, STATE_CAP - held + 1),
            RosterUpdate::Failure(RosterFailure::TooLarge)
        );
        assert_eq!(
            update(Some(&changed.roster), &parsed, 1, true, usize::MAX),
            RosterUpdate::NoChange
        );
    }

    #[test]
    fn a_friends_file_over_the_cap_or_the_read_limit_is_too_large() {
        let bytes = br#"{"updatedAt":5,"friends":{"11":{"userId":"11"}}}"#;
        let ReadRoster::Loaded(roster) = read_friends(bytes) else {
            panic!("the file did not read");
        };
        let held = roster.held_bytes();
        assert!(matches!(
            read_friends_with_cap(bytes, held),
            ReadRoster::Loaded(_)
        ));
        assert_eq!(read_friends_with_cap(bytes, held - 1), ReadRoster::TooLarge);
        let dir = c2::temp_dir("cap-friends");
        let file = dir.join("friends.json");
        std::fs::File::create(&file)
            .unwrap()
            .set_len(READ_LIMIT + 1)
            .unwrap();
        assert_eq!(read_friends_file(&file), ReadRoster::TooLarge);
        assert_eq!(
            read_friends_file(&dir.join("missing.json")),
            ReadRoster::Unreadable
        );
        std::fs::remove_dir_all(&dir).unwrap();
        fn shared<T: Send + Sync>() {}
        shared::<FriendRoster>();
        shared::<RosterUpdate>();
    }

    fn amplifying_followers(slots: usize) -> Vec<u8> {
        let mut body = String::from(
            r#"{"cache":{"updated":{"userGame":[{"userId":"7001","name":"A"}],"userFollower":[{"followerInfo":[{"type":1,"userId":"11","userSvtLeaderHash":["#,
        );
        for i in 0..slots {
            if i > 0 {
                body.push(',');
            }
            body.push_str(r#"{"svtId":1}"#);
        }
        body.push_str(r#"]}]}]},"serverTime":5}}"#);
        body.into_bytes()
    }

    fn amplifying_friend_top(friends: usize) -> Vec<u8> {
        let mut body = String::from(
            r#"{"cache":{"replaced":{"tblFriend":[{"userId":"7001","friendId":"1"},{"userId":"2","friendId":"7001"}]},"updated":{"userGame":[{"userId":"7001","name":"A"}],"otherUserGame":["#,
        );
        for i in 0..friends {
            if i > 0 {
                body.push(',');
            }
            body.push_str(&format!(r#"{{"userId":"{i}"}}"#));
        }
        body.push_str(r#"]},"serverTime":5}}"#);
        body.into_bytes()
    }

    fn unlimited() -> Options {
        Options {
            extract_limit: usize::MAX,
            ..Options::default()
        }
    }

    fn refused_with(parsed: &ParsedResponse) -> Option<RosterFailure> {
        match parsed.friends.as_deref() {
            Some(FriendInput::Refused { failure, .. }) => Some(*failure),
            _ => None,
        }
    }

    fn same_state_and_facts(path: &str, refused: &ParsedResponse, full: &ParsedResponse) {
        assert_eq!(refused.sections, full.sections);
        assert_eq!(refused.response_text, full.response_text);
        assert_eq!(refused.facts, full.facts);
        assert_eq!(refused.replaces_account, full.replaces_account);
        let state = small_state();
        let merged = merge(Some(&state), refused, path, 1, 0);
        assert_eq!(merged, merge(Some(&state), full, path, 1, 0));
        assert!(matches!(merged.result, Merge::Changed(_)), "{path}");
    }

    #[test]
    fn an_amplifying_support_list_is_refused_before_the_limit_and_keeps_its_state_and_facts() {
        let path = "follower/list";
        let body = amplifying_followers(500_000);
        let refused = parse_response_with(path, &body, None, Options::default()).unwrap();
        let full = parse_response_with(path, &body, None, unlimited()).unwrap();
        let held = full.friends.as_deref().map_or(0, FriendInput::held_bytes);
        println!(
            "c2 extract {path}: body={} held without a limit={held}",
            body.len()
        );
        assert!(held > EXTRACT_LIMIT, "held {held} body {}", body.len());
        assert_eq!(refused_with(&refused), Some(RosterFailure::TooLarge));
        assert!(refused.held_bytes() < full.held_bytes());
        same_state_and_facts(path, &refused, &full);
        assert!(refused.facts.has_follower_info);
        let previous = FriendRoster::default();
        assert_eq!(
            update(Some(&previous), &refused, 1, true, 0),
            RosterUpdate::Failure(RosterFailure::TooLarge)
        );
        assert_eq!(update(None, &refused, 1, true, 0), RosterUpdate::NoChange);
    }

    #[test]
    fn an_amplifying_friend_list_is_refused_before_the_limit_and_keeps_its_state_and_facts() {
        let path = "friend/top";
        let body = amplifying_friend_top(400_000);
        let refused = parse_response_with(path, &body, None, Options::default()).unwrap();
        let full = parse_response_with(path, &body, None, unlimited()).unwrap();
        let held = full.friends.as_deref().map_or(0, FriendInput::held_bytes);
        println!(
            "c2 extract {path}: body={} held without a limit={held}",
            body.len()
        );
        assert!(held > EXTRACT_LIMIT, "held {held} body {}", body.len());
        assert_eq!(refused_with(&refused), Some(RosterFailure::TooLarge));
        same_state_and_facts(path, &refused, &full);
        assert_eq!(
            refused.facts.friend_owner.as_deref(),
            Some(b"7001".as_slice())
        );
        assert_eq!(
            update(None, &refused, 1, true, 0),
            RosterUpdate::Failure(RosterFailure::TooLarge)
        );
    }

    #[test]
    fn a_refused_extraction_drops_the_roster_input_and_the_diagnostic_but_nothing_else() {
        for (path, body) in [
            ("follower/list", amplifying_followers(2_000)),
            ("friend/top", amplifying_friend_top(2_000)),
        ] {
            let small = Options {
                extract_limit: 10_000,
                ..Options::default()
            };
            let refused = parse_response_with(path, &body, None, small).unwrap();
            let full = parse_response_with(path, &body, None, Options::default()).unwrap();
            assert_eq!(
                refused_with(&refused),
                Some(RosterFailure::TooLarge),
                "{path}"
            );
            assert_eq!(refused_with(&full), None, "{path}");
            assert_eq!(diagnostic_bytes(&refused, b"KR", 1), None, "{path}");
            assert!(diagnostic_bytes(&full, b"KR", 1).is_some(), "{path}");
            same_state_and_facts(path, &refused, &full);
        }
    }

    fn wide_first_row(keys: usize, width: usize) -> Vec<u8> {
        let mut body = br#"{"cache":{"updated":{"otherUserGame":[{"userId":"1""#.to_vec();
        for i in 0..keys {
            body.extend_from_slice(b",\"");
            body.extend(std::iter::repeat_n(0x01u8, width));
            body.extend_from_slice(format!("{i}\":0").as_bytes());
        }
        body.extend_from_slice(br#"}]},"serverTime":5}}"#);
        body
    }

    #[test]
    fn a_diagnostic_that_escapes_past_the_limit_is_dropped_and_the_roster_input_stays() {
        let path = "friend/top";
        let body = wide_first_row(30_000, 1_000);
        let parsed = fga_capture::parse_response(path, &body, None).unwrap();
        let fields = parsed.friend_fields.as_deref().unwrap();
        let wide = fields.to_bytes_within(b"KR", 1, usize::MAX).unwrap();
        println!(
            "c2 diagnostic: body={} held={} output={}",
            body.len(),
            fields.held_bytes(),
            wide.len()
        );
        assert!(fields.held_bytes() < EXTRACT_LIMIT);
        assert!(wide.len() > DIAGNOSTIC_LIMIT);
        drop(wide);
        assert_eq!(diagnostic_bytes(&parsed, b"KR", 1), None);
        assert!(matches!(
            parsed.friends.as_deref(),
            Some(FriendInput::Top(_))
        ));
        assert!(parsed.sections.is_some());
    }

    #[test]
    fn a_diagnostic_at_its_limit_is_written_and_one_byte_more_is_not() {
        let body = wide_first_row(3, 4);
        let parsed = fga_capture::parse_response("friend/top", &body, None).unwrap();
        let fields = parsed.friend_fields.as_deref().unwrap();
        let bytes = fields.to_bytes(b"JP", 7).unwrap();
        assert_eq!(diagnostic_bytes(&parsed, b"JP", 7), Some(bytes.clone()));
        assert_eq!(
            fields.to_bytes_within(b"JP", 7, bytes.len()),
            Some(bytes.clone())
        );
        assert_eq!(fields.to_bytes_within(b"JP", 7, bytes.len() - 1), None);
    }
}
