import {NextRequest} from "next/server";
import {proxyCommentMutation} from "@/lib/commentMutation";


/**
 * Toggles the authenticated user's reaction to a review-game comment.
 *
 * Requires a trusted Origin/Referer before using the session cookie, matching
 * the comment-archive mutation proxy.
 */
export async function POST(
    req: NextRequest,
    {params}: { params: Promise<{ commentId: string }> },
) {
    const {commentId} = await params;
    // The helper owns the whole gate order — origin, then the session cookie, then the lazy
    // body parse — so a request without a cookie never reads the body, and the sanitized
    // missing-auth log lives in one place.
    return proxyCommentMutation(req, {
        route: "comments/reactions",
        path: `/api/review-game/comments/${encodeURIComponent(commentId)}/reactions`,
        commentId,
        parseBody: () => req.json(),
        errorMessage: "Failed to toggle reaction",
    });
}
