#[cfg(test)]
#[path = "support/c2.rs"]
mod c2;

#[cfg(test)]
mod checks {
    use super::c2;
    use fga_capture::ParsedResponse;
    use fga_capture::legacy::{
        DropReason, LegacyFolder, LegacyRoot, folder_without_summary, legacy_root,
    };
    use fga_capture::merge::{Merge, MergeFailure, merge};
    use fga_capture::roster::{
        FriendRoster, ReadRoster, RosterFailure, RosterUpdate, read_friends, read_friends_file,
        read_friends_with_cap, update,
    };
    use fga_capture::state::{
        AccountState, READ_LIMIT, ReadOptions, ReadState, STATE_CAP, STATE_FILE, read_state,
        read_state_file, read_state_with, takes_fast_path, temp_path, write_state_file,
    };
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
}
