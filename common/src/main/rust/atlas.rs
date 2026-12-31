use crate::material::{MAPS, Surface};
use crate::texture::MAX_BYTES;
use crate::{Error, ImageData, Model, Result};
use std::cmp::Reverse;

type Rectangle = [u32; 4];

pub(crate) struct Atlas {
    pub image: ImageData,
    pub regions: [Rectangle; MAPS.len()],
}

struct Tile<'a> {
    index: usize,
    source: &'a ImageData,
}

struct Layout {
    width: u32,
    height: u32,
    regions: Vec<Rectangle>,
}

impl Layout {
    fn pack(tiles: &[Tile<'_>], width_limit: u32, limit: u32) -> Option<Self> {
        let mut regions = Vec::with_capacity(tiles.len());
        let mut shelves: Vec<(u32, u32, u32)> = Vec::new();
        let mut height = 0;
        let mut width = 0;
        for tile in tiles {
            let image = tile.source;
            let row = shelves
                .iter_mut()
                .filter(|(x, _, _)| x + image.width <= width_limit)
                .min_by_key(|(_, _, h)| *h);
            let (x, y, _) = match row {
                Some(row) => row,
                None => {
                    if image.height > limit - height {
                        return None;
                    }
                    shelves.push((0, height, image.height));
                    height += image.height;
                    shelves.last_mut()?
                }
            };
            regions.push([*x, *y, image.width, image.height]);
            *x += image.width;
            width = width.max(*x);
        }
        Some(Self {
            width,
            height,
            regions,
        })
    }

    fn area(&self) -> u64 {
        u64::from(self.width) * u64::from(self.height)
    }
}

impl Atlas {
    // Pack original texels once. UV transforms, filtering and channel color spaces
    // stay independent even if several glTF samplers share the same image.
    pub fn build(model: &Model, surface: &Surface, limit: u32) -> Result<Option<Self>> {
        let mut tiles = Vec::new();
        let mut images = [None; MAPS.len()];
        let mut total = 0;
        for (map, image) in surface.maps.iter().zip(&mut images) {
            if map.texture < 0.0 {
                continue;
            }
            let index = model
                .textures
                .get(map.texture as usize)
                .ok_or(Error::Input)?
                .image;
            *image = Some(index);
            if tiles.iter().any(|tile: &Tile| tile.index == index) {
                continue;
            }
            let source = model.images.get(index).ok_or(Error::Input)?;
            total += source.pixels.len();
            if source.width.max(source.height) > limit || total > MAX_BYTES {
                return Ok(None);
            }
            tiles.push(Tile { index, source });
        }
        if tiles.is_empty() {
            return Ok(Some(Self {
                image: ImageData {
                    width: 1,
                    height: 1,
                    pixels: vec![255; 4],
                },
                regions: [[0; 4]; MAPS.len()],
            }));
        }
        tiles.sort_unstable_by_key(|tile| Reverse((tile.source.height, tile.source.width)));
        let widest = tiles
            .iter()
            .map(|tile| tile.source.width)
            .max()
            .ok_or(Error::Input)?;
        let mut widths = vec![widest, limit];
        for start in 0..tiles.len() {
            let mut width = 0;
            for tile in &tiles[start..] {
                width += tile.source.width;
                if width > limit {
                    break;
                }
                if width > widest {
                    widths.push(width);
                }
            }
        }
        widths.sort_unstable();
        widths.dedup();
        let best = widths
            .into_iter()
            .filter_map(|width| Layout::pack(&tiles, width, limit))
            .min_by_key(|layout| (layout.area(), layout.width.max(layout.height)));
        let Some(layout) = best.filter(|layout| layout.area() <= MAX_BYTES as u64 / 4) else {
            return Ok(None);
        };
        let mut pixels = vec![0; layout.area() as usize * 4];
        let mut regions = [[0; 4]; MAPS.len()];
        for (tile, region) in tiles.iter().zip(layout.regions) {
            let [x, y, w, _] = region;
            let row = layout.width as usize * 4;
            let offset = y as usize * row + x as usize * 4;
            for (i, input) in tile.source.pixels.chunks_exact(w as usize * 4).enumerate() {
                let start = offset + i * row;
                pixels[start..start + input.len()].copy_from_slice(input);
            }
            for (image, output) in images.iter().zip(&mut regions) {
                if *image == Some(tile.index) {
                    *output = region;
                }
            }
        }
        Ok(Some(Self {
            image: ImageData {
                width: layout.width,
                height: layout.height,
                pixels,
            },
            regions,
        }))
    }
}
