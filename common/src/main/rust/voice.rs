use std::f64::consts::TAU;

fn energy(samples: &[i16], frequency: f64, rate: f64) -> f64 {
    let factor = 2. * (TAU * frequency / rate).cos();
    let (mut first, mut second) = (0., 0.);
    for &sample in samples {
        let next = f64::from(sample) + factor * first - second;
        second = first;
        first = next;
    }
    (first * first + second * second - factor * first * second).max(0.)
}

pub(crate) fn analyze(samples: &[i16], rate: u32) -> [f32; 5] {
    let squares = samples.iter().map(|&v| f64::from(v).powi(2)).sum::<f64>();
    let level = (squares / samples.len() as f64).sqrt() / -f64::from(i16::MIN);
    if level == 0. {
        return [0.; 5];
    }
    let mut bands = [0.; 6];
    for (octave, power) in bands.iter_mut().enumerate() {
        let center = 250. * (1 << octave) as f64;
        for step in [-1., 0., 1.] {
            let frequency = center * 2_f64.powf(step / 3.);
            if frequency < f64::from(rate) / 2. {
                *power += energy(samples, frequency, f64::from(rate));
            }
        }
    }
    let [low, mid, open, front, high, noise] = bands.map(f64::sqrt);
    let sum = low + mid + open + front + high + noise + f64::EPSILON;
    let active = level.sqrt().min(1.);
    [
        level,
        active * (mid + open) / sum,
        active * (low + mid) / sum,
        active * (open + front) / sum,
        active * (high + noise) / sum,
    ]
    .map(|v| v as f32)
}
