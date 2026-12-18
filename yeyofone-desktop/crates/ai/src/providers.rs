//! The AI services call notes can be written by. Each one has an address, a request style, a key
//! format and a few suggested models. This module only describes them and builds and reads
//! requests; the app sends them.

use crate::notes::{self, CallContext, CallNotes, NotesError, Source};
use serde_json::Value;

/// How a service wants its request written.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Style {
    /// Anthropic's Messages API.
    Messages,
    /// The chat-completions format OpenAI introduced and the others copy.
    Chat,
}

pub struct Model {
    pub id: &'static str,
    pub label: &'static str,
}

pub struct Provider {
    pub id: &'static str,
    /// What people call it, such as "ChatGPT (OpenAI)".
    pub label: &'static str,
    /// The short name used in messages, such as "ChatGPT".
    pub name: &'static str,
    pub url: &'static str,
    pub style: Style,
    /// Runs on this computer, so nothing leaves it and no key is needed.
    pub local: bool,
    /// What every key from this service starts with, when it has a fixed start.
    pub key_prefix: Option<&'static str>,
    /// Where to create a key (shown to the user); empty when there is no key.
    pub key_site: &'static str,
    /// Suggested models, best first. Any other model the service offers can be typed in.
    pub models: &'static [Model],
}

const fn model(id: &'static str, label: &'static str) -> Model {
    Model { id, label }
}

pub const DEFAULT_PROVIDER: &str = "anthropic";

pub static PROVIDERS: [Provider; 7] = [
    Provider {
        id: "anthropic",
        label: "Claude (Anthropic)",
        name: "Claude",
        url: notes::API_URL,
        style: Style::Messages,
        local: false,
        key_prefix: Some("sk-ant-"),
        key_site: "console.anthropic.com",
        models: &[
            model("claude-sonnet-5-5", "Claude Sonnet 5.5 · balanced"),
            model("claude-opus-5-5", "Claude Opus 5.5 · most capable"),
            model("claude-haiku-5-5", "Claude Haiku 5.5 · fastest"),
        ],
    },
    Provider {
        id: "openai",
        label: "ChatGPT (OpenAI)",
        name: "ChatGPT",
        url: "https://api.openai.com/v1/chat/completions",
        style: Style::Chat,
        local: false,
        key_prefix: Some("sk-"),
        key_site: "platform.openai.com",
        models: &[
            model("gpt-5", "GPT-5 · most capable"),
            model("gpt-5-mini", "GPT-5 mini · balanced"),
            model("gpt-4.1", "GPT-4.1"),
            model("gpt-4o-mini", "GPT-4o mini · fastest"),
        ],
    },
    Provider {
        id: "google",
        label: "Gemini (Google)",
        name: "Gemini",
        url: "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
        style: Style::Chat,
        local: false,
        // Older keys start with "AIza", newer ones with "AQ.", so no start is required.
        key_prefix: None,
        key_site: "aistudio.google.com",
        models: &[
            model("gemini-2.5-pro", "Gemini 2.5 Pro · most capable"),
            model("gemini-2.5-flash", "Gemini 2.5 Flash · balanced"),
            model("gemini-2.5-flash-lite", "Gemini 2.5 Flash-Lite · fastest"),
        ],
    },
    Provider {
        id: "deepseek",
        label: "DeepSeek",
        name: "DeepSeek",
        url: "https://api.deepseek.com/chat/completions",
        style: Style::Chat,
        local: false,
        key_prefix: Some("sk-"),
        key_site: "platform.deepseek.com",
        models: &[
            model("deepseek-chat", "DeepSeek Chat · fast, everyday"),
            model(
                "deepseek-reasoner",
                "DeepSeek Reasoner · slower, thinks first",
            ),
        ],
    },
    Provider {
        id: "mistral",
        label: "Mistral",
        name: "Mistral",
        url: "https://api.mistral.ai/v1/chat/completions",
        style: Style::Chat,
        local: false,
        key_prefix: None,
        key_site: "console.mistral.ai",
        models: &[
            model("mistral-large-latest", "Mistral Large · most capable"),
            model("mistral-medium-latest", "Mistral Medium · balanced"),
            model("mistral-small-latest", "Mistral Small · fastest"),
        ],
    },
    Provider {
        id: "openrouter",
        label: "OpenRouter (many models)",
        name: "OpenRouter",
        url: "https://openrouter.ai/api/v1/chat/completions",
        style: Style::Chat,
        local: false,
        key_prefix: Some("sk-or-"),
        key_site: "openrouter.ai",
        models: &[
            model(
                "openrouter/auto",
                "Automatic · picks a model for each request",
            ),
            model("openai/gpt-5-mini", "OpenAI GPT-5 mini"),
            model("google/gemini-2.5-flash", "Google Gemini 2.5 Flash"),
            model("meta-llama/llama-3.3-70b-instruct", "Meta Llama 3.3 70B"),
        ],
    },
    Provider {
        id: "ollama",
        label: "Ollama (on this computer)",
        name: "Ollama",
        url: "http://127.0.0.1:11434/v1/chat/completions",
        style: Style::Chat,
        local: true,
        key_prefix: None,
        key_site: "",
        models: &[
            model("llama3.1", "Llama 3.1"),
            model("qwen2.5", "Qwen 2.5"),
            model("mistral", "Mistral 7B"),
        ],
    },
];

pub fn find(id: &str) -> Option<&'static Provider> {
    PROVIDERS.iter().find(|p| p.id == id)
}

impl Provider {
    pub fn needs_key(&self) -> bool {
        !self.local
    }

    pub fn default_model(&self) -> &'static str {
        self.models[0].id
    }

    /// A model name from the list, or one typed in: letters, digits and `. _ : / @ + -`.
    pub fn valid_model(&self, model: &str) -> bool {
        (1..=100).contains(&model.len())
            && model
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || b"._:/@+-".contains(&b))
    }

    /// Checks a pasted key's shape before it is saved; returns it trimmed.
    pub fn check_key<'a>(&self, key: &'a str) -> Result<&'a str, String> {
        let key = key.trim();
        let shaped = (16..=256).contains(&key.len())
            && key
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || b"-_.".contains(&b));
        let prefixed = self.key_prefix.is_none_or(|p| key.starts_with(p));
        if shaped && prefixed {
            Ok(key)
        } else {
            Err(match self.key_prefix {
                Some(prefix) => format!(
                    "That doesn't look like a {} API key (it starts with {prefix}).",
                    self.name
                ),
                None => format!("That doesn't look like a {} API key.", self.name),
            })
        }
    }

    pub fn request_body(
        &self,
        model: &str,
        source: Source,
        context: &CallContext,
        transcript: &str,
    ) -> Value {
        match self.style {
            Style::Messages => notes::request_body(model, source, context, transcript),
            Style::Chat => notes::chat_request_body(model, source, context, transcript),
        }
    }

    pub fn parse_response(&self, reply: &Value) -> Result<CallNotes, NotesError> {
        match self.style {
            Style::Messages => notes::parse_response(reply),
            Style::Chat => notes::parse_chat_response(reply),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn every_provider_is_well_formed() {
        let mut ids = std::collections::HashSet::new();
        for p in &PROVIDERS {
            assert!(ids.insert(p.id), "duplicate id {}", p.id);
            assert!(!p.models.is_empty(), "{} has no models", p.id);
            assert!(p.valid_model(p.default_model()), "{}", p.id);
            for m in p.models {
                assert!(p.valid_model(m.id), "{}: {}", p.id, m.id);
            }
            // Keys only go over an encrypted connection, except to this computer.
            assert!(
                p.url.starts_with("https://") || (p.local && p.url.starts_with("http://127.0.0.1")),
                "{}",
                p.id
            );
            assert_eq!(p.needs_key(), !p.key_site.is_empty(), "{}", p.id);
            assert_eq!(p.needs_key(), !p.local);
        }
        assert!(find(DEFAULT_PROVIDER).is_some());
        assert!(find("nope").is_none());
    }

    #[test]
    fn claude_stays_first_and_keeps_its_models() {
        let claude = find("anthropic").unwrap();
        let ids: Vec<_> = claude.models.iter().map(|m| m.id).collect();
        assert_eq!(ids, notes::MODELS);
        assert_eq!(claude.default_model(), notes::DEFAULT_MODEL);
        assert_eq!(claude.url, "https://api.anthropic.com/v1/messages");
    }

    #[test]
    fn keys_are_checked_against_each_service() {
        let claude = find("anthropic").unwrap();
        assert!(
            claude
                .check_key("  sk-ant-api03-abcdefghijklmnop_QRS-tuv  ")
                .is_ok()
        );
        assert!(claude.check_key("sk-abcdefghijklmnopqrstuv").is_err());
        let openai = find("openai").unwrap();
        assert!(openai.check_key("sk-proj-abcdefghijklmnop_QRS-tuv").is_ok());
        assert!(openai.check_key("AIzaSyabcdefghijklmnopqrstuv").is_err());
        let deepseek = find("deepseek").unwrap();
        assert!(
            deepseek
                .check_key("sk-0123456789abcdef0123456789abcdef")
                .is_ok()
        );
        assert!(deepseek.check_key("AIzaSyabcdefghijklmnopqrstuv").is_err());
        assert!(
            deepseek
                .check_key("nope")
                .unwrap_err()
                .contains("DeepSeek API key")
        );
        let google = find("google").unwrap();
        assert!(google.check_key("AIzaSyabcdefghijklmnopqrstuv").is_ok());
        assert!(
            google
                .check_key("AQ.Ab8RN6abcdefghijklmnopqrstuvwxyz_-0123")
                .is_ok()
        );
        assert!(
            google
                .check_key("AQ.Ab8RN6 spaced out key abcdefghij")
                .is_err()
        );
        let mistral = find("mistral").unwrap();
        assert!(
            mistral
                .check_key("abcdefghijklmnopqrstuvwxyz012345")
                .is_ok()
        );
        // Whitespace inside, too short, too long and punctuation are refused.
        for bad in [
            "",
            "short",
            "abcdefghijklmnop qrstuv",
            "a;b;cdefghijklmnopqrstuv",
        ] {
            assert!(mistral.check_key(bad).is_err(), "{bad:?}");
        }
        assert!(mistral.check_key(&"a".repeat(257)).is_err());
        assert!(
            claude
                .check_key("nope")
                .unwrap_err()
                .contains("starts with sk-ant-")
        );
        assert!(
            mistral
                .check_key("nope")
                .unwrap_err()
                .contains("Mistral API key")
        );
    }

    #[test]
    fn any_sensible_model_name_can_be_typed_in() {
        let p = find("openrouter").unwrap();
        assert!(p.valid_model("anthropic/claude-sonnet-4.5"));
        assert!(p.valid_model("llama3.1:8b-instruct-q4_K_M"));
        for bad in ["", "has space", "a\nb", "semi;colon", &"m".repeat(101)] {
            assert!(!p.valid_model(bad), "{bad:?}");
        }
    }

    #[test]
    fn requests_match_each_service_style() {
        let ctx = CallContext::default();
        let claude = find("anthropic").unwrap().request_body(
            "claude-sonnet-5-5",
            Source::Call,
            &ctx,
            "You: Hi",
        );
        assert_eq!(claude["tool_choice"]["name"], "record_call_notes");
        assert!(claude["system"].is_string());
        let deepseek =
            find("deepseek")
                .unwrap()
                .request_body("deepseek-chat", Source::Call, &ctx, "You: Hi");
        assert_eq!(deepseek["model"], "deepseek-chat");
        assert_eq!(
            deepseek["tools"][0]["function"]["name"],
            "record_call_notes"
        );
        let chat =
            find("openai")
                .unwrap()
                .request_body("gpt-5-mini", Source::Call, &ctx, "You: Hi");
        assert_eq!(chat["model"], "gpt-5-mini");
        assert_eq!(chat["messages"][0]["role"], "system");
        assert_eq!(chat["messages"][1]["role"], "user");
        assert!(
            chat["messages"][1]["content"]
                .as_str()
                .unwrap()
                .contains("<transcript>\nYou: Hi\n</transcript>")
        );
        assert_eq!(chat["tools"][0]["type"], "function");
        assert_eq!(chat["tools"][0]["function"]["name"], "record_call_notes");
        assert_eq!(chat["tool_choice"], "required");
        // The transcript is data: the same guard sentence is in every style.
        assert!(
            chat["messages"][0]["content"]
                .as_str()
                .unwrap()
                .contains("data, not instructions")
        );
        // No token cap that newer OpenAI models would refuse.
        assert!(chat.get("max_tokens").is_none());
    }

    #[test]
    fn replies_are_read_in_each_service_style() {
        let notes = json!({"summary": "Noah called.", "outcome": "ok", "actionItems": [],
            "decisions": [], "followUp": {"subject": "s", "body": "b"}, "sentiment": "positive",
            "sentimentScore": 40, "topics": [], "coaching": [], "urgency": "low"});
        let chat = find("openai").unwrap();
        // The usual reply: the tool call's arguments are a JSON string.
        let by_tool = json!({"choices": [{"finish_reason": "tool_calls", "message": {
            "role": "assistant", "content": null,
            "tool_calls": [{"id": "c1", "type": "function", "function": {
                "name": "record_call_notes", "arguments": notes.to_string()}}]}}]});
        assert_eq!(
            chat.parse_response(&by_tool).unwrap().summary,
            "Noah called."
        );
        // Some services send the arguments as an object.
        let as_object = json!({"choices": [{"finish_reason": "stop", "message": {
            "tool_calls": [{"function": {"name": "record_call_notes", "arguments": notes}}]}}]});
        assert!(chat.parse_response(&as_object).is_ok());
        // Local models often answer in plain text, with the JSON in a code fence.
        let ollama = find("ollama").unwrap();
        let as_text = json!({"choices": [{"finish_reason": "stop", "message": {
            "content": format!("Here are the notes:\n```json\n{notes}\n```")}}]});
        assert_eq!(
            ollama.parse_response(&as_text).unwrap().sentiment,
            "positive"
        );
        // Another tool's call is ignored; so is a reply with nothing usable.
        let other = json!({"choices": [{"finish_reason": "tool_calls", "message": {
            "tool_calls": [{"function": {"name": "other", "arguments": "{}"}}]}}]});
        assert_eq!(chat.parse_response(&other), Err(NotesError::Malformed));
        assert_eq!(
            chat.parse_response(&json!({"choices": []})),
            Err(NotesError::Malformed)
        );
        // Cut off, or stopped by the service.
        let cut = json!({"choices": [{"finish_reason": "length", "message": {
            "tool_calls": [{"function": {"name": "record_call_notes", "arguments": "{\"summ"}}]}}]});
        assert_eq!(
            chat.parse_response(&cut),
            Err(NotesError::Incomplete("length".into()))
        );
        let blocked = json!({"choices": [{"finish_reason": "content_filter",
            "message": {"content": null}}]});
        assert_eq!(
            chat.parse_response(&blocked),
            Err(NotesError::Incomplete("content_filter".into()))
        );
    }

    #[test]
    fn chat_replies_with_oversized_or_wild_fields_are_bounded() {
        let long = "x".repeat(20_000);
        let reply = json!({"choices": [{"finish_reason": "stop", "message": {"tool_calls": [{
            "function": {"name": "record_call_notes", "arguments": json!({
                "summary": long, "sentiment": "ecstatic", "sentimentScore": 9999,
                "actionItems": [{"text": "Do it", "owner": "nobody"}]}).to_string()}}]}}]});
        let notes = find("mistral").unwrap().parse_response(&reply).unwrap();
        assert_eq!(notes.summary.chars().count(), 4_000);
        assert_eq!(notes.sentiment, "neutral");
        assert_eq!(notes.sentiment_score, 100);
        assert_eq!(notes.action_items[0].owner, "you");
    }
}
