//! Нарезка кадров на пакеты, которые помещаются в одну передачу Bluetooth.

const FIRST: u8 = 0x80;
const LAST: u8 = 0x40;
const COUNTER_MASK: u8 = 0x3F;
/// Больше этого ни один честный кадр не занимает.
const MAX_FRAME: usize = 16 * 1024;

#[derive(Debug, Default)]
pub(crate) struct Splitter {
    counter: u8,
}

impl Splitter {
    pub fn split(&mut self, frame: &[u8], mtu: usize) -> Vec<Vec<u8>> {
        let chunks: Vec<&[u8]> = frame.chunks(mtu.saturating_sub(1).max(1)).collect();
        let last = chunks.len().saturating_sub(1);
        chunks
            .into_iter()
            .enumerate()
            .map(|(index, chunk)| {
                let mut header = self.counter;
                self.counter = (self.counter + 1) & COUNTER_MASK;
                if index == 0 {
                    header |= FIRST;
                }
                if index == last {
                    header |= LAST;
                }
                let mut packet = Vec::with_capacity(chunk.len() + 1);
                packet.push(header);
                packet.extend_from_slice(chunk);
                packet
            })
            .collect()
    }
}

/// Собирает кадры обратно. Если пакет потерялся, кадр целиком отбрасывается:
/// отправитель не получит подтверждения и пришлёт данные заново.
#[derive(Debug, Default)]
pub(crate) struct Assembler {
    buffer: Vec<u8>,
    next: Option<u8>,
}

impl Assembler {
    pub fn push(&mut self, packet: &[u8]) -> Option<Vec<u8>> {
        let (&header, chunk) = packet.split_first()?;
        let counter = header & COUNTER_MASK;
        if header & FIRST != 0 {
            self.buffer.clear();
        } else if self.next != Some(counter) {
            self.next = None;
            return None;
        }
        if self.buffer.len() + chunk.len() > MAX_FRAME {
            self.next = None;
            return None;
        }
        self.buffer.extend_from_slice(chunk);
        if header & LAST != 0 {
            self.next = None;
            return Some(std::mem::take(&mut self.buffer));
        }
        self.next = Some((counter + 1) & COUNTER_MASK);
        None
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn frames_survive_any_mtu() {
        let frame: Vec<u8> = (0..700).map(|n| n as u8).collect();
        for mtu in [20, 185, 512, 1000] {
            let (mut splitter, mut assembler) = (Splitter::default(), Assembler::default());
            for _ in 0..3 {
                let packets = splitter.split(&frame, mtu);
                assert!(packets.iter().all(|packet| packet.len() <= mtu));
                let restored: Vec<_> = packets.iter().filter_map(|packet| assembler.push(packet)).collect();
                assert_eq!(restored, [frame.clone()]);
            }
        }
    }

    #[test]
    fn lost_packet_drops_only_its_frame() {
        let (mut splitter, mut assembler) = (Splitter::default(), Assembler::default());
        let mut packets = splitter.split(&[1; 50], 20);
        packets.remove(1);
        assert!(packets.iter().all(|packet| assembler.push(packet).is_none()));
        let restored: Vec<_> = splitter.split(&[2; 50], 20).iter().filter_map(|p| assembler.push(p)).collect();
        assert_eq!(restored, [vec![2; 50]]);
    }
}
