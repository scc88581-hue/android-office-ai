use std::cell::Cell;

thread_local! {
    static LAST_TOKEN: Cell<u32> = const { Cell::new(0) };
}

pub(super) fn new_token() -> u32 {
    LAST_TOKEN.with(|last| {
        let next = last.get().checked_add(1).expect("file delivery token exhausted");
        last.set(next);
        next
    })
}

/// Only one file is in transit. Acknowledgements are scoped to that individual
/// write so a delayed or duplicate success can never commit a later export.
pub(super) struct PendingFile<I, F> {
    files: I,
    after: Option<F>,
    token: u32,
    exhausted: bool,
}

impl<I: Iterator, F> PendingFile<I, F> {
    pub(super) fn new(files: I, after: F) -> Self {
        Self { files, after: Some(after), token: 0, exhausted: false }
    }

    pub(super) fn next(&mut self) -> Option<I::Item> {
        debug_assert!(self.token == 0 && self.after.is_some());
        let item = self.files.next();
        if item.is_some() { self.token = new_token(); } else { self.exhausted = true; }
        item
    }

    pub(super) fn token(&self) -> u32 { self.token }

    pub(super) fn acknowledge(&mut self, token: u32, written: bool) -> bool {
        if token == 0 || self.token != token { return false; }
        self.token = 0;
        if !written { self.after = None; }
        true
    }

    pub(super) fn finish(self) -> Option<F> {
        if self.exhausted { self.after } else { None }
    }
}

pub(super) fn restored_redactions(applied: usize, delivered: usize, undone: usize, branched: bool) -> bool {
    undone > 0 || branched || applied < delivered
}
