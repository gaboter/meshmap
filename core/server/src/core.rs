//! Ядро игры в своём потоке. Остальные части шлют ему события и смотрят на готовый снимок.

use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::PathBuf;
use std::sync::Arc;
use std::thread;
use std::time::Duration;

use base64::engine::general_purpose::STANDARD;
use base64::Engine as _;
use meshmap_engine::{Action, Answer, Engine, EngineError, Event, Outcome, Query, Refusal, Snapshot};
use tokio::sync::{mpsc, oneshot, watch};
use tokio::time::{interval, sleep_until, Instant, MissedTickBehavior};

use crate::clock::now;
use crate::history::Recorder;
use crate::journal::{self, Part};
use crate::phones::Phones;

/// Сколько событий может ждать ядра. Дальше телефоны притормаживают сами.
const INBOX: usize = 1024;
/// Снимок собирается не чаще: при сотнях телефонов меняется он постоянно.
const SNAPSHOT_EVERY: Duration = Duration::from_millis(250);
const TICK: Duration = Duration::from_secs(1);

enum Message {
    Event(Event),
    Request(Event, oneshot::Sender<Result<(), Refused>>),
    Query(Query, oneshot::Sender<Answer>),
}

/// Почему ядро не сделало то, о чём попросили.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Refused {
    By(Refusal),
    Broken,
}

#[derive(Clone)]
pub struct Core {
    inbox: mpsc::Sender<Message>,
    state: watch::Receiver<Arc<Snapshot>>,
}

impl Core {
    /// `resume`: продолжить игру, которая шла в прошлый раз.
    pub fn start(path: PathBuf, resume: bool, phones: Arc<Phones>, recorder: Recorder) -> Result<Self, EngineError> {
        let mut engine = Engine::open_server(&path)?;
        let first = if resume { engine.restore(now())? } else { Outcome::default() };
        let (inbox, messages) = mpsc::channel(INBOX);
        let (publish, state) = watch::channel(Arc::new(engine.snapshot(now())?));
        let mut worker = Worker { engine, phones, recorder, publish, changed: true };
        worker.act(first);
        let spawned = thread::Builder::new().name("core".into()).spawn(move || worker.run(messages, path));
        spawned.expect("Windows не дала создать поток");
        Ok(Self { inbox, state })
    }

    pub fn snapshot(&self) -> Arc<Snapshot> {
        self.state.borrow().clone()
    }

    pub fn watch(&self) -> watch::Receiver<Arc<Snapshot>> {
        self.state.clone()
    }

    pub async fn tell(&self, event: Event) {
        let _ = self.inbox.send(Message::Event(event)).await;
    }

    /// Ждёт, пока событие подействует: после ответа снимок уже новый.
    pub async fn request(&self, event: Event) -> Result<(), Refused> {
        let (reply, answer) = oneshot::channel();
        self.inbox.send(Message::Request(event, reply)).await.map_err(|_| Refused::Broken)?;
        answer.await.unwrap_or(Err(Refused::Broken))
    }

    pub async fn answer(&self, query: Query) -> Option<Answer> {
        let (reply, answer) = oneshot::channel();
        self.inbox.send(Message::Query(query, reply)).await.ok()?;
        answer.await.ok()
    }
}

struct Worker {
    engine: Engine,
    phones: Arc<Phones>,
    recorder: Recorder,
    publish: watch::Sender<Arc<Snapshot>>,
    /// Снимок устарел, пора собрать новый.
    changed: bool,
}

impl Worker {
    /// Сбой в ядре не должен оставить отряд без сервера: открываем базу заново и продолжаем.
    fn run(mut self, mut messages: mpsc::Receiver<Message>, path: PathBuf) {
        let runtime = tokio::runtime::Builder::new_current_thread().enable_time().build().expect("часы потока");
        while catch_unwind(AssertUnwindSafe(|| runtime.block_on(self.work(&mut messages)))).is_err() {
            thread::sleep(TICK);
            self.phones.disconnect_all();
            match Engine::open_server(&path).and_then(|mut engine| engine.restore(now()).map(|outcome| (engine, outcome))) {
                Ok((engine, outcome)) => {
                    self.engine = engine;
                    self.act(outcome);
                }
                Err(error) => {
                    journal::error(Part::Core, "core_lost", "Ядро не поднялось после сбоя", &[("why", &error)]);
                    return;
                }
            }
        }
    }

    async fn work(&mut self, messages: &mut mpsc::Receiver<Message>) {
        let mut ticks = interval(TICK);
        ticks.set_missed_tick_behavior(MissedTickBehavior::Delay);
        let mut published = Instant::now() - SNAPSHOT_EVERY;
        loop {
            tokio::select! {
                biased;
                _ = sleep_until(published + SNAPSHOT_EVERY), if self.changed => {
                    self.show();
                    published = Instant::now();
                }
                _ = ticks.tick() => drop(self.dispatch(Event::Tick)),
                message = messages.recv() => match message {
                    None => return,
                    Some(Message::Event(event)) => drop(self.dispatch(event)),
                    Some(Message::Request(event, reply)) => {
                        let done = self.dispatch(event);
                        self.show();
                        let _ = reply.send(done);
                    }
                    Some(Message::Query(query, reply)) => match self.engine.answer(query, now()) {
                        Ok(answer) => drop(reply.send(answer)),
                        Err(error) => broken("answer", &error),
                    },
                },
            }
        }
    }

    fn dispatch(&mut self, event: Event) -> Result<(), Refused> {
        match self.engine.dispatch(event, now()) {
            Ok(outcome) => {
                let refusal = outcome.refusal;
                self.act(outcome);
                refusal.map_or(Ok(()), |refusal| Err(Refused::By(refusal)))
            }
            Err(error) => {
                broken("dispatch", &error);
                Err(Refused::Broken)
            }
        }
    }

    fn act(&mut self, outcome: Outcome) {
        self.changed |= outcome.changed;
        for action in outcome.actions {
            match action {
                Action::Send { link, data } => {
                    let packet = STANDARD.decode(data).expect("ядро само собрало этот Base64");
                    self.phones.send_packet(link, packet);
                }
                Action::Disconnect { link } => self.phones.disconnect(link, "ядро не узнало телефон"),
                // Радио у компьютера нет.
                Action::StartRadio { .. } | Action::StopRadio | Action::Connect { .. } => {}
            }
        }
    }

    fn show(&mut self) {
        self.changed = false;
        match self.engine.snapshot(now()) {
            Ok(snapshot) => {
                if let Some(game) = &snapshot.game {
                    self.recorder.record(game);
                }
                self.publish.send_replace(Arc::new(snapshot));
            }
            Err(error) => broken("snapshot", &error),
        }
    }
}

fn broken(work: &str, error: &EngineError) {
    journal::error(Part::Core, "core_error", "Ядро не справилось", &[("work", &work), ("why", error)]);
}
