/**
 * Normalizes a publisher-supplied URL to absolute https, upgrading http:// and
 * protocol-relative values and rejecting other schemes with "".
 */
export function normalizeHttpsUrl(url: string | null | undefined): string {
    if (!url) return "";
    if (url.startsWith("https://")) return url;
    if (url.startsWith("//")) return `https:${url}`;
    if (url.startsWith("http://")) return `https://${url.substring(7)}`;
    if (url.includes("://")) return "";
    return url;
}
