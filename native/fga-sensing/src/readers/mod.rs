//! Readers: the step after the recogniser, which decides whether a recognised text is a value
//! the automation may act on. A recogniser says what it sees; a reader says what it is sure of.

pub mod among_digits;
pub mod bond;
pub mod gift_count;
pub mod np_level;
pub mod np_turns;
pub mod skill_level;
pub mod support_score;
pub mod weekly;
