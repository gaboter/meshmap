//! Ядро приложения. На вход событие и текущее время, на выход список действий.
//!
//! Ядро не трогает железо, поэтому в телефоне и в симуляторе работает один и тот же код.

mod api;
mod buttons;
mod engine;
mod game;
mod hex;
mod recorder;
mod server;
mod snapshot;
mod tracker;

pub use api::{Action, Event, Fix, MapPlace, MarkerType, Now, Outcome, PaceType, PaintType, Query, Refusal};
pub use buttons::standard_vitals;
pub use engine::{Engine, EngineError, Role};
pub use snapshot::{
    Answer, CodeSnapshot, GameCard, GameSnapshot, LinkSnapshot, LinkState, LinksSnapshot, MarkerSnapshot, OfferSnapshot, OfferState, PaceSnapshot, Place,
    PlayerSnapshot, RecordingSnapshot, ServerCardSnapshot, ServerSnapshot, Snapshot, TrackCard, TrackPointSnapshot, TrackSnapshot,
    TrailSnapshot, VitalsSnapshot,
};
