import {pageMetadata} from "@/lib/seo";

export const metadata = pageMetadata({
    title: "Imprint",
    description: "Legal information and ownership details for Steam5.org.",
    path: "/imprint",
    robots: {index: false, follow: true},
    twitter: false,
});

export default function ImprintPage() {
    return (
        <section className="container">
            <h1>Imprint</h1>
            <p>Steam5.org</p>
            <p>
                <strong>Owner</strong>: Luca Nerlich
            </p>
            <p>
                Website: <a href="https://lucanerlich.com" target="_blank" rel="noopener noreferrer">lucanerlich.com</a>
            </p>
        </section>
    );
}


