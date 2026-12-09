//! Bounded blocking queue. Producers wait while it is full, so a slow consumer slows the network down instead
//! of letting memory grow. Every wait wakes up periodically to notice a stop request.

use std::collections::VecDeque;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Condvar, Mutex, MutexGuard};
use std::time::Duration;

const WAIT_SLICE: Duration = Duration::from_millis(50);

pub struct BoundedQueue<T> {
    state: Mutex<VecDeque<T>>,
    changed: Condvar,
    capacity: usize,
}

impl<T> BoundedQueue<T> {
    pub fn new(capacity: usize) -> Self {
        BoundedQueue { state: Mutex::new(VecDeque::with_capacity(capacity)), changed: Condvar::new(), capacity }
    }

    fn lock(&self) -> MutexGuard<'_, VecDeque<T>> {
        self.state.lock().unwrap_or_else(|poisoned| poisoned.into_inner())
    }

    /// Blocks while full. Returns the item back if `stop` was raised while waiting.
    pub fn push(&self, item: T, stop: &AtomicBool) -> Result<(), T> {
        let mut items = self.lock();
        while items.len() >= self.capacity {
            if stop.load(Ordering::Relaxed) {
                return Err(item);
            }
            items = self.changed.wait_timeout(items, WAIT_SLICE).unwrap_or_else(|p| p.into_inner()).0;
        }
        items.push_back(item);
        self.changed.notify_all();
        Ok(())
    }

    /// Blocks until an item arrives or `stop` is raised.
    pub fn pop(&self, stop: &AtomicBool) -> Option<T> {
        let mut items = self.lock();
        loop {
            if let Some(item) = items.pop_front() {
                self.changed.notify_all();
                return Some(item);
            }
            if stop.load(Ordering::Relaxed) {
                return None;
            }
            items = self.changed.wait_timeout(items, WAIT_SLICE).unwrap_or_else(|p| p.into_inner()).0;
        }
    }

    /// Removes the front item if `take` accepts it; never blocks.
    pub fn pop_if(&self, take: impl FnOnce(&T) -> bool) -> Option<T> {
        let mut items = self.lock();
        if items.front().is_some_and(take) {
            let item = items.pop_front();
            self.changed.notify_all();
            item
        } else {
            None
        }
    }

    pub fn clear(&self) {
        self.lock().clear();
        self.changed.notify_all();
    }

    /// Runs `f` on the queued items under the lock and wakes waiters afterwards.
    pub fn with_items<R>(&self, f: impl FnOnce(&mut VecDeque<T>) -> R) -> R {
        let result = f(&mut self.lock());
        self.changed.notify_all();
        result
    }

    pub fn len(&self) -> usize {
        self.lock().len()
    }

    pub fn is_empty(&self) -> bool {
        self.len() == 0
    }

    /// Wakes every waiter, for example after raising the stop flag.
    pub fn wake(&self) {
        self.changed.notify_all();
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Arc;
    use std::thread;

    #[test]
    fn producer_blocks_until_consumer_takes() {
        let queue = Arc::new(BoundedQueue::new(2));
        let stop = Arc::new(AtomicBool::new(false));
        queue.push(1, &stop).unwrap();
        queue.push(2, &stop).unwrap();
        let producer = {
            let (queue, stop) = (queue.clone(), stop.clone());
            thread::spawn(move || queue.push(3, &stop))
        };
        thread::sleep(Duration::from_millis(100));
        assert_eq!(queue.len(), 2);
        assert_eq!(queue.pop(&stop), Some(1));
        producer.join().unwrap().unwrap();
        assert_eq!(queue.len(), 2);
    }

    #[test]
    fn stop_releases_blocked_producer() {
        let queue = Arc::new(BoundedQueue::new(1));
        let stop = Arc::new(AtomicBool::new(false));
        queue.push(1, &stop).unwrap();
        let producer = {
            let (queue, stop) = (queue.clone(), stop.clone());
            thread::spawn(move || queue.push(2, &stop))
        };
        stop.store(true, Ordering::Relaxed);
        queue.wake();
        assert_eq!(producer.join().unwrap(), Err(2));
    }
}
