"use client";
import { useState } from "react";
import Link from "next/link";
import { Sparkles, Copy, CheckCircle2, ShieldCheck } from "lucide-react";
import type { BrandSlug } from "@/lib/types";
type Package = { mode: string; label: string; headlineSuggestions: string[]; summary: string; tags: string[]; seoDescription: string; altText: string; requiresHumanApproval: boolean; related?: { source_id: string; slug: string; title: string; relevance: number; reason: string }[]; validationNotes?: string[] };
export function AIWorkbench({ title, dek, body, brand, onApply, onApplyAltText, onApplyTags }: { title: string; dek: string; body: string; brand: BrandSlug; onApply?: (text: string) => void; onApplyAltText?: (text: string) => void; onApplyTags?: (tags: string[]) => void }) {
  const [result, setResult] = useState<Package | null>(null); const [loading, setLoading] = useState(false); const [error, setError] = useState(""); const [copied, setCopied] = useState(""); const [streamText, setStreamText] = useState(""); const [imageDescription, setImageDescription] = useState(""); const [externalConsent, setExternalConsent] = useState(false);
  async function generate() {
    const consentForThisRequest = externalConsent;
    setExternalConsent(false);
    setLoading(true); setError("");
    try {
      const response = await fetch("/api/assistant", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ title: title || "Untitled story", dek, body, brand, imageDescription, allowExternalProcessing: consentForThisRequest }) });
      const data = await response.json();
      if (!response.ok) throw new Error(data.error || "Assistant unavailable.");
      setResult(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Assistant unavailable.");
    } finally {
      setLoading(false);
    }
  }
  async function stream() {
    const consentForThisRequest = externalConsent;
    setExternalConsent(false);
    setStreamText(""); setError("");
    try {
      const response = await fetch("/api/assistant/stream", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ title, dek, body, brand, imageDescription, allowExternalProcessing: consentForThisRequest }) });
      if (!response.ok || !response.body) throw new Error(await response.text() || "Could not start the writing stream.");
      const reader = response.body.getReader(); const decoder = new TextDecoder();
      while (true) { const { value, done } = await reader.read(); if (done) break; setStreamText((current) => current + decoder.decode(value, { stream: true })); }
    } catch (err) {
      setError(err instanceof Error ? err.message : "Streaming unavailable.");
    }
  }
  async function copy(value: string, key: string) { await navigator.clipboard?.writeText(value); setCopied(key); window.setTimeout(() => setCopied(""), 1500); }
  return <div className="ai-workbench"><div className="ai-heading"><span className="ai-icon"><Sparkles size={16} /></span><div><span className="eyebrow">EDITION INTELLIGENCE</span><h3>Editorial assistant</h3></div></div><p className="ai-intro">A second set of eyes for the work — never a substitute for editorial judgement.</p><label className="ai-image-description">VISIBLE IMAGE DETAILS (OPTIONAL)<textarea rows={2} value={imageDescription} onChange={(e) => setImageDescription(e.target.value)} placeholder="Describe what is visibly in the image for an alt-text suggestion…" /></label><label className="ai-consent"><input type="checkbox" checked={externalConsent} onChange={(event) => setExternalConsent(event.target.checked)} /> I have clearance to send this draft to the configured external AI provider, if provider-backed mode is enabled. I will not include confidential or personal data without approval.</label><button className="button-dark full-button" onClick={generate} disabled={loading || !title.trim()}>{loading ? "THINKING…" : "GENERATE STORY PACKAGE"} <Sparkles size={14} /></button>{error && <p className="form-error">{error}</p>}
    {result && <div className="ai-results"><div className="ai-demo-label">{result.label}</div><span className="eyebrow">HEADLINE DIRECTIONS</span>{result.headlineSuggestions.map((item, index) => <div className="ai-suggestion" key={item}><span>0{index + 1}</span><p>{item}</p><button aria-label="Copy headline" onClick={() => copy(item, item)}>{copied === item ? <CheckCircle2 size={14} /> : <Copy size={14} />}</button></div>)}<div className="ai-output"><span className="eyebrow">SUMMARY</span><p>{result.summary}</p><button className="text-action" onClick={() => onApply?.(result.summary)}>USE AS DECK</button></div><div className="ai-output"><span className="eyebrow">SUGGESTED TAGS</span><p>{result.tags.join(" · ")}</p><button className="text-action" onClick={() => onApplyTags?.(result.tags)}>ADD SUGGESTED TAGS</button></div><div className="ai-output"><span className="eyebrow">SEO DESCRIPTION</span><p>{result.seoDescription}</p><button className="text-action" onClick={() => copy(result.seoDescription, "seo")}>{copied === "seo" ? "COPIED" : "COPY DESCRIPTION"}</button></div><div className="ai-output"><span className="eyebrow">IMAGE ALT-TEXT SUGGESTION</span><p>{result.altText}</p><button className="text-action" onClick={() => onApplyAltText?.(result.altText)}>USE ALT-TEXT IN DRAFT</button></div>{Boolean(result.related?.length) && <div className="ai-output"><span className="eyebrow">RELATED INTERNAL SOURCES</span>{result.related?.map((source) => <p key={source.source_id}><Link href={`/${brand}/${source.slug}`} target="_blank" rel="noreferrer"><strong>{source.title} ↗</strong></Link><br />{source.reason} <small>({Math.round(source.relevance * 100)}% relevance)</small></p>)}</div>}</div>}
    {result && Boolean(result.validationNotes?.length) && <div className="ai-output"><span className="eyebrow">SOURCE & REVIEW NOTES</span><ul>{result.validationNotes?.map((note, index) => <li key={index}>{note}</li>)}</ul></div>}
    <div className="ai-stream"><span className="eyebrow">STREAMING EDITORIAL NOTE</span><button className="text-action" onClick={stream}>REQUEST A WRITING NOTE ↗</button>{streamText && <p aria-live="polite">{streamText}</p>}</div>
    <div className="ai-trust"><ShieldCheck size={16} /><div><strong>Human approval required</strong><p>Suggestions are never saved or published automatically. Demo mode makes no external model request. Provider-backed mode requires server approval and the consent above; draft text may be sent to the configured provider. Verify facts, sources, rights and bias before use.</p></div></div>
  </div>;
}
