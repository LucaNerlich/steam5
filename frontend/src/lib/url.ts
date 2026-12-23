/**
 * Normalizes a publisher-supplied URL for media sources: upgrades http:// and protocol-relative
 * values to https, returns "" for other explicit schemes (including mixed-case https), and passes
 * anything else — relative URLs included — through unchanged. Callers must still require an
 * absolute https result before using it in next/image or a video source.
 */
export function normalizeHttpsUrl(url: string | null | undefined): string {
    if (!url) return "";
    if (url.startsWith("https://")) return url;
    if (url.startsWith("//")) return `https:${url}`;
    if (url.startsWith("http://")) return `https://${url.substring(7)}`;
    if (url.includes("://")) return "";
    return url;
}
