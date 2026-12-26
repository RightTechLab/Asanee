use std::fmt;

/// A credential. It prints as dots, so it cannot leak through `{:?}`.
#[derive(Clone, PartialEq, Eq)]
pub struct Secret(String);

impl Secret {
    pub fn new(value: impl Into<String>) -> Secret {
        Secret(value.into())
    }

    pub fn expose(&self) -> &str {
        &self.0
    }
}

impl fmt::Debug for Secret {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str("•••")
    }
}

/// The platform's Keychain or Keystore.
pub trait SecretStore: Send + Sync {
    fn put(&self, key: &str, value: &Secret);
    fn get(&self, key: &str) -> Option<Secret>;
    fn remove(&self, key: &str);
}
