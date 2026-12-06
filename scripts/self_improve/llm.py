"""A small, dependency-free client for any OpenAI-compatible chat endpoint (DeepSeek, OpenRouter and similar).

Free models are slow, rate limited and sometimes wrong, so this client is defensive: a hard budget on calls and
input size, bounded retries with back-off, a timeout on every request, and error messages that never contain the key.
"""

from __future__ import annotations

import json
import re
import time
import urllib.error
import urllib.request
from dataclasses import dataclass
from typing import Callable, Protocol, Sequence

Message = dict[str, str]


class LlmError(Exception):
    """The model could not be reached or answered with nothing usable."""


class BudgetExceeded(LlmError):
    """The run used up its allowance of model calls or input text. The run must stop, not retry."""


@dataclass
class Budget:
    max_calls: int
    max_input_chars: int
    calls: int = 0
    input_chars: int = 0

    def charge(self, messages: list[Message]) -> None:
        size = sum(len(m.get("content", "")) for m in messages)
        if self.calls + 1 > self.max_calls:
            raise BudgetExceeded(f"model call limit reached ({self.max_calls})")
        if self.input_chars + size > self.max_input_chars:
            raise BudgetExceeded(f"model input limit reached ({self.max_input_chars} characters)")
        self.calls += 1
        self.input_chars += size


class LlmClient(Protocol):
    def complete(self, messages: list[Message], *, model: str, temperature: float, max_tokens: int) -> str: ...


_THINK = re.compile(r"<think>.*?</think>", re.DOTALL | re.IGNORECASE)


def clean_reply(text: str) -> str:
    """Drop hidden-reasoning blocks some models print inline."""
    return _THINK.sub("", text).strip()


def chat_url(base_url: str) -> str:
    base = base_url.strip().rstrip("/")
    if not base.lower().startswith("https://"):
        raise LlmError("the model address must start with https://")
    return base if base.endswith("/chat/completions") else base + "/chat/completions"


class OpenAiCompatClient:
    def __init__(
        self,
        base_url: str,
        api_key: str,
        timeout: int,
        budget: Budget,
        *,
        sleep: Callable[[float], None] = time.sleep,
        opener: Callable[..., object] | None = None,
    ) -> None:
        if not api_key.strip():
            raise LlmError("no model API key is configured")
        self._url = chat_url(base_url)
        self._key = api_key.strip()
        self._timeout = timeout
        self._budget = budget
        self._sleep = sleep
        self._open = opener or urllib.request.urlopen

    def complete(self, messages: list[Message], *, model: str, temperature: float, max_tokens: int) -> str:
        self._budget.charge(messages)
        body = json.dumps({
            "model": model,
            "messages": messages,
            "temperature": temperature,
            "max_tokens": max_tokens,
            "stream": False,
        }).encode("utf-8")
        last = "unknown error"
        for attempt, delay in enumerate((0, 4, 12), start=1):
            if delay:
                self._sleep(delay)
            req = urllib.request.Request(
                self._url, data=body, method="POST",
                headers={"Content-Type": "application/json", "Authorization": "Bearer " + self._key,
                         "User-Agent": "jarvis-self-improve/1"},
            )
            try:
                with self._open(req, timeout=self._timeout) as resp:  # type: ignore[misc]
                    payload = json.loads(resp.read().decode("utf-8"))
            except urllib.error.HTTPError as exc:
                last = f"HTTP {exc.code}"
                if exc.code in (429, 500, 502, 503, 504, 529):
                    continue
                raise LlmError(f"the model service refused the request ({last})") from None
            except (urllib.error.URLError, TimeoutError, ConnectionError, OSError) as exc:
                last = type(exc).__name__
                continue
            except (ValueError, UnicodeDecodeError):
                last = "unreadable response"
                continue
            try:
                content = payload["choices"][0]["message"]["content"]
            except (KeyError, IndexError, TypeError):
                last = "unexpected response shape"
                continue
            text = clean_reply(content) if isinstance(content, str) else ""
            if text:
                return text
            last = "empty reply"
        raise LlmError(f"the model did not give a usable answer after 3 tries ({last})")


def extract_json_object(text: str) -> dict:
    """Pull the first JSON object out of a reply that may wrap it in prose or a code fence."""
    start = text.find("{")
    while start != -1:
        depth, in_str, esc = 0, False, False
        for i in range(start, len(text)):
            c = text[i]
            if in_str:
                if esc:
                    esc = False
                elif c == "\\":
                    esc = True
                elif c == '"':
                    in_str = False
                continue
            if c == '"':
                in_str = True
            elif c == "{":
                depth += 1
            elif c == "}":
                depth -= 1
                if depth == 0:
                    try:
                        value = json.loads(text[start : i + 1])
                    except ValueError:
                        break
                    if isinstance(value, dict):
                        return value
                    break
        start = text.find("{", start + 1)
    raise LlmError("the reply did not contain a JSON object")


def _repair_json(candidate: str) -> str:
    """Fix what weak models get wrong in JSON: single quotes, trailing commas, Python literals, comments."""
    text = re.sub(r"//[^\n]*", "", candidate)
    text = re.sub(r",\s*([}\]])", r"\1", text)
    if '"' not in text:
        text = text.replace("'", '"')
    text = re.sub(r"\bTrue\b", "true", text)
    text = re.sub(r"\bFalse\b", "false", text)
    text = re.sub(r"\bNone\b", "null", text)
    return text


def lenient_json_object(text: str) -> dict:
    """Like :func:`extract_json_object`, but also accepts the usual near-misses."""
    try:
        return extract_json_object(text)
    except LlmError:
        pass
    start, end = text.find("{"), text.rfind("}")
    if start != -1 and end > start:
        try:
            value = json.loads(_repair_json(text[start : end + 1]))
            if isinstance(value, dict):
                return value
        except ValueError:
            pass
    raise LlmError("the reply did not contain a readable JSON object")


class FallbackClient:
    """Tries the preferred model, then each of the others, when a model can not be reached or gives nothing usable.

    Budget errors are never retried on another model: a spent budget means the run must stop."""

    def __init__(self, inner: LlmClient, models: Sequence[str]) -> None:
        self._inner = inner
        self._models = [m for m in dict.fromkeys(models) if m]

    @property
    def models(self) -> list[str]:
        return list(self._models)

    def complete(self, messages: list[Message], *, model: str, temperature: float, max_tokens: int) -> str:
        order = [model] + [m for m in self._models if m != model]
        last: LlmError | None = None
        for candidate in order:
            try:
                return self._inner.complete(messages, model=candidate, temperature=temperature, max_tokens=max_tokens)
            except BudgetExceeded:
                raise
            except LlmError as exc:
                last = exc
        raise last or LlmError("no model is configured")
