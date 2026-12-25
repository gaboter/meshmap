//! Ядро приложения. На вход событие и текущее время, на выход список действий.
//!
//! Ядро не трогает железо, поэтому в телефоне и в симуляторе работает один и тот же код.

mod api;
mod engine;
mod game;
mod recorder;
mod server;
mod snapshot;
mod tracker;

pub use api::{Action, Event, Fix, MarkerType, Now, Outcome, Query, Refusal, VitalsType};
pub use engine::{Engine, EngineError, Role};
pub use snapshot::{
    Answer, CodeSnapshot, GameCard, GameSnapshot, LinkSnapshot, LinkState, LinksSnapshot, MarkerSnapshot, Place, PlayerSnapshot, ServerCardSnapshot,
    RecordingSnapshot, ServerSnapshot, Snapshot, TrackCard, TrackPointSnapshot, TrailSnapshot,
};
