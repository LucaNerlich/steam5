import type {MetadataRoute} from 'next'
import {SITE_BASE} from '@/lib/seo';

export default function robots(): MetadataRoute.Robots {
    return {
        rules: {
            userAgent: '*',
            allow: '/',
            disallow: '/api/',
        },
        sitemap: `${SITE_BASE}/sitemap.xml`,
        host: SITE_BASE,
    }
}
