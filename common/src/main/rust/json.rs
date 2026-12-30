use crate::{Error, Result};
pub use sonic_rs::{JsonContainerTrait, JsonValueTrait, Value};

pub fn parse(bytes: &[u8]) -> Result<Value> {
    let data = bytes.strip_prefix(b"\xef\xbb\xbf").unwrap_or(bytes);
    let mut parser = sonic_rs::Deserializer::from_slice(data).use_rawnumber();
    let root = parser.deserialize().map_err(|_| Error::Input)?;
    parser.end().map_err(|_| Error::Input)?;
    Ok(root)
}

pub trait Json {
    fn required(&self, key: &str) -> Result<&Value>;
    fn values(&self) -> Result<&[Value]>;
    fn list(&self, key: &str) -> Result<&[Value]>;
    fn entry(&self, key: &str, index: usize) -> Result<&Value>;
    fn unsigned(&self) -> Result<u32>;
    fn id(&self, key: &str) -> Result<usize>;
    fn index_of(&self, key: &str) -> Result<Option<usize>>;
    fn uint(&self, key: &str, default: u32) -> Result<u32>;
    fn flag(&self, key: &str, default: bool) -> Result<bool>;
    fn number(&self) -> Result<f32>;
    fn read_floats(&self, target: &mut [f32]) -> Result<()>;
    fn float(&self, key: &str, default: f32) -> Result<f32>;
    fn vector<const N: usize>(&self) -> Result<[f32; N]>;
    fn vec_or<const N: usize>(&self, key: &str, default: [f32; N]) -> Result<[f32; N]>;
    fn text(&self, key: &str) -> Option<&str>;
    fn extension(&self, key: &str) -> Option<&Value>;
}

impl Json for Value {
    fn required(&self, key: &str) -> Result<&Value> {
        self.get(key).ok_or(Error::Input)
    }
    fn values(&self) -> Result<&[Value]> {
        self.as_array().map(|a| a.as_slice()).ok_or(Error::Input)
    }
    fn list(&self, key: &str) -> Result<&[Value]> {
        self.get(key).map_or(Ok(&[]), Json::values)
    }
    fn entry(&self, key: &str, index: usize) -> Result<&Value> {
        self.required(key)?.get(index).ok_or(Error::Input)
    }
    fn unsigned(&self) -> Result<u32> {
        self.as_raw_number()
            .and_then(|n| n.as_str().parse().ok())
            .ok_or(Error::Input)
    }
    fn id(&self, key: &str) -> Result<usize> {
        Ok(self.required(key)?.unsigned()? as usize)
    }
    fn index_of(&self, key: &str) -> Result<Option<usize>> {
        self.get(key)
            .map(|v| v.unsigned().map(|n| n as usize))
            .transpose()
    }
    fn uint(&self, key: &str, default: u32) -> Result<u32> {
        self.get(key).map_or(Ok(default), Json::unsigned)
    }
    fn flag(&self, key: &str, default: bool) -> Result<bool> {
        self.get(key)
            .map_or(Ok(default), |v| v.as_bool().ok_or(Error::Input))
    }
    fn number(&self) -> Result<f32> {
        self.as_raw_number()
            .and_then(|n| n.as_str().parse::<f32>().ok())
            .filter(|v| v.is_finite())
            .ok_or(Error::Input)
    }
    fn float(&self, key: &str, default: f32) -> Result<f32> {
        self.get(key).map_or(Ok(default), Json::number)
    }
    fn read_floats(&self, target: &mut [f32]) -> Result<()> {
        let values = self.values()?;
        if values.len() != target.len() {
            return Err(Error::Layout);
        }
        for (dst, v) in target.iter_mut().zip(values) {
            *dst = v.number()?;
        }
        Ok(())
    }
    fn vector<const N: usize>(&self) -> Result<[f32; N]> {
        let mut result = [0.; N];
        self.read_floats(&mut result)?;
        Ok(result)
    }
    fn vec_or<const N: usize>(&self, key: &str, default: [f32; N]) -> Result<[f32; N]> {
        self.get(key).map_or(Ok(default), Json::vector)
    }
    fn text(&self, key: &str) -> Option<&str> {
        self.get(key)?.as_str()
    }
    fn extension(&self, key: &str) -> Option<&Value> {
        self.get("extensions")?.get(key)
    }
}

pub fn data_url(uri: &str) -> Result<Vec<u8>> {
    let (head, data) = uri.split_once(',').ok_or(Error::Input)?;
    if !head
        .rsplit_once(';')
        .is_some_and(|(_, mode)| mode.eq_ignore_ascii_case("base64"))
        || data.len() < 2
    {
        return Err(Error::Input);
    }
    let bytes = data.as_bytes();
    let codec = if bytes.len().is_multiple_of(4) {
        base64_simd::STANDARD
    } else {
        base64_simd::STANDARD_NO_PAD
    };
    codec.decode_to_vec(bytes).map_err(|_| Error::Input)
}
