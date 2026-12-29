#!/usr/bin/env python3
"""Offline source checks for the provider-help screen and reader navigation.

Does not exercise SwiftUI layout, OAuth, or network calls; run the app on
an Apple simulator/device for interaction checks.
"""
from pathlib import Path
import re
import json

root = Path(__file__).resolve().parents[1] / "Replay"

def translations(locale):
    contents = (root / f"{locale}.lproj" / "Localizable.strings").read_text(encoding="utf-8")
    entries = re.findall(r'^("(?:\\.|[^"\\])*")\s*=\s*("(?:\\.|[^"\\])*");\s*$', contents, flags=re.M)
    pairs = [(json.loads(key), json.loads(value)) for key, value in entries]
    result = dict(pairs)
    assert len(result) == len(pairs), f"{locale}: duplicate localization keys"
    assert all(value.strip() for value in result.values()), f"{locale}: empty translation"
    return result

ru, en, de = [translations(locale) for locale in ("ru", "en", "de")]
assert set(ru) == set(en) == set(de), "Interface language key sets differ"
settings = (root / "SettingsView.swift").read_text(encoding="utf-8")
models = (root / "ModelClient.swift").read_text(encoding="utf-8")
reader = (root / "StoryReader.swift").read_text(encoding="utf-8")
guide = settings.split("private struct ReplayProviderGuide:", 1)[1]
providers_match = re.search(r'\bproviders\s*=\s*\[([^\]]+)\]', models)
assert providers_match, "Cannot find supported provider IDs"
providers = set(re.findall(r'"([^"]+)"', providers_match.group(1)))
instructions = dict(re.findall(r'case "([^"]+)":return "(guide\.[^"]+)"', guide))
assert providers == set(instructions), (providers, instructions)
for key in instructions.values():
    assert key in ru and key in en and key in de
urls = dict(re.findall(r'case "([^"]+)":address="(https://[^"]+)"', guide))
assert set(urls) == providers - {"Демо"}
assert "chatgpt.com/settings/usage" in settings and "chatgpt.com/settings/usage" in reader
assert 'accessibilityIdentifier("provider-guide")' in settings
assert 'accessibilityIdentifier("reader-jump")' in reader
assert 'transcriptAtBottom ? "reader-beginning" : "reader-end"' in reader
assert 'transcriptAtBottom ? .top : .bottom' in reader
assert 'transcriptAtBottom ? .up : .down' in reader
assert '.onPreferenceChange(ReplayTranscriptBottomKey.self)' in reader
assert 'if reduceMotion { proxy.scrollTo' in reader
for key in ("В начало новеллы", "В конец новеллы", "Используется план ChatGPT", "Управление использованием"):
    assert key in ru and key in en and key in de
print(f"Verified {len(ru)} RU/EN/DE keys; provider-help coverage ({len(providers)} providers); reader jump wiring.")
