use super::{jbig2_segment, render_first_page, RenderedPage};
use hayro::hayro_syntax::Pdf;
use std::sync::Arc;

/// A 100 × 100 pt page drawing image XObject `/Im` (`width` × `height`, `entries`, stream
/// `data`) over the square 25..75, as `content` says, with objects from 6 up in `objects`.
fn image_page(width: u32, height: u32, entries: &str, data: &[u8], content: &str, objects: &[u8]) -> Vec<u8> {
    let mut pdf = format!(
        "%PDF-1.7\n1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj\n2 0 obj << /Type /Pages /Kids [3 0 R] /Count 1 >> endobj\n\
         3 0 obj << /Type /Page /Parent 2 0 R /MediaBox [0 0 100 100] /Contents 4 0 R /Resources << /XObject << /Im 5 0 R >> >> >> endobj\n\
         4 0 obj << /Length {} >> stream\n{content}\nendstream endobj\n",
        content.len()
    )
    .into_bytes();
    pdf.extend_from_slice(objects);
    pdf.extend_from_slice(
        format!("5 0 obj << /Type /XObject /Subtype /Image /Width {width} /Height {height} {entries} /Length {} >> stream\n", data.len()).as_bytes(),
    );
    pdf.extend_from_slice(data);
    pdf.extend_from_slice(b"\nendstream endobj\ntrailer << /Root 1 0 R >>\n%%EOF\n");
    pdf
}

/// The page's pixel at `(x, y)`, top-down, rendered at 72 dpi.
fn pixel(page: &RenderedPage, x: usize, y: usize) -> [u8; 4] {
    let at = (y * page.width as usize + x) * 4;
    page.rgba[at..at + 4].try_into().unwrap()
}

const DRAW_IN_THE_MIDDLE: &str = "q 50 0 0 50 25 25 cm /Im Do Q";

/// Bits, most significant first, as T.4 and T.6 codes are written.
#[derive(Default)]
struct Bits {
    bytes: Vec<u8>,
    used: u32,
}

impl Bits {
    fn put(&mut self, code: &str) {
        for bit in code.bytes() {
            if self.used.is_multiple_of(8) {
                self.bytes.push(0);
            }
            if bit == b'1' {
                *self.bytes.last_mut().unwrap() |= 0x80 >> (self.used % 8);
            }
            self.used += 1;
        }
    }
}

/// A JBIG2 page of 4,100 × 65,535 (268,693,500 pixels, just past 2^28), white on its left 2,048
/// columns and black on the rest: one immediate generic region over the page, MMR coded (ITU-T
/// T.88 6.2.6, which codes it as T.6 does). Its first row is a horizontal mode (`001`), a white run
/// of 2,048 (extended make-up code 2048, then terminating code 0) and a black run of 2,052 (make-up
/// 2048, terminating 4); every row after it repeats the one above, two vertical modes of 0 (`1`).
fn half_black_mmr_page() -> (u32, u32, Vec<u8>) {
    let (width, height) = (4100_u32, 65535_u32);
    let mut mmr = Bits::default();
    mmr.put("001");
    mmr.put("000000010011");
    mmr.put("00110101");
    mmr.put("000000010011");
    mmr.put("011");
    for _ in 1..height {
        mmr.put("11");
    }
    let mut page = Vec::new();
    page.extend_from_slice(&width.to_be_bytes());
    page.extend_from_slice(&height.to_be_bytes());
    page.extend_from_slice(&[0; 8]); // resolution
    page.extend_from_slice(&[0, 0, 0]); // flags (default pixel white), striping
    let mut region = Vec::new();
    region.extend_from_slice(&width.to_be_bytes());
    region.extend_from_slice(&height.to_be_bytes());
    region.extend_from_slice(&[0; 9]); // x, y, combination operator
    region.push(1); // MMR
    region.extend_from_slice(&mmr.bytes);
    let mut stream = Vec::new();
    jbig2_segment(&mut stream, 0, 48, &[], &page);
    jbig2_segment(&mut stream, 1, 38, &[], &region);
    (width, height, stream)
}

/// A JBIG2 image past 2^28 pixels is reduced by the smallest whole factor that keeps it within
/// 2^25 pixels (3 here, to 1,367 × 21,845), each sample the share of white among the pixels of its
/// block: white left of the edge between columns 2,047 and 2,048, black right of it, two thirds
/// white in the block across it, and black in the last column, which is two pixels wide. A caller
/// that doesn't take it reduced gets it refused, as before.
#[test]
fn a_reduced_jbig2_image_averages_each_block_of_pixels() {
    use hayro::hayro_syntax::object::stream::ImageDecodeParams;
    let (width, height, stream) = half_black_mmr_page();
    let pdf = image_page(width, height, "/BitsPerComponent 1 /ColorSpace /DeviceGray /Filter /JBIG2Decode", &stream, DRAW_IN_THE_MIDDLE, b"");
    let pdf = Pdf::new(Arc::new(pdf)).expect("parses");
    let image = pdf.objects().into_iter().filter_map(|object| object.into_stream()).find(|stream| !stream.filters().is_empty()).unwrap();
    let params = ImageDecodeParams { width, height, reduce_past_full_size: true, ..ImageDecodeParams::default() };
    let decoded = image.decoded_image(&params).expect("decodes reduced");
    let data = decoded.image_data.unwrap();
    assert_eq!((data.width, data.height, data.bits_per_component), (1367, 21845, 8));
    assert_eq!(decoded.data.len(), 1367 * 21845);
    for row in [0, 1, 10_000, 21_844] {
        let samples = &decoded.data[row * 1367..][..1367];
        assert!(samples[..682].iter().all(|&s| s == 255), "row {row}: white left of the edge");
        assert_eq!(samples[682], 170, "row {row}: the block across the edge, two of its three columns white");
        assert!(samples[683..].iter().all(|&s| s == 0), "row {row}: black right of it, the narrow last column included");
    }
    assert!(image.decoded_image(&ImageDecodeParams { reduce_past_full_size: false, ..params }).is_err(), "refused at full size");

    // Drawn, it is the same: white on the left of its area, black on the right.
    let page = render_first_page(image_page(
        width,
        height,
        "/BitsPerComponent 1 /ColorSpace /DeviceGray /Filter /JBIG2Decode",
        &stream,
        DRAW_IN_THE_MIDDLE,
        b"",
    ));
    assert!(page.warnings.is_empty(), "{:?}", page.warnings);
    assert_eq!(pixel(&page, 30, 50), [255, 255, 255, 255], "white on its left");
    assert_eq!(pixel(&page, 70, 50), [0, 0, 0, 255], "black on its right");
}
