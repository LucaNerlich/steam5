import React from "react";
import Image from "next/image";
import Link from "next/link";
import {formatAwardMetric, rankClassName} from "@/lib/seasons";
import type {AwardView} from "@/types/seasons";

/** One award placement row, shared by the seasons index and season recap pages. */
export default function SeasonAwardPlacement({award}: { award: AwardView }): React.ReactElement {
    return (
        <li className="season-card__placement">
            <span className={rankClassName(award.placementLevel)}>#{award.placementLevel}</span>
            <Link href={`/profile/${encodeURIComponent(award.steamId)}`}
                  className="season-card__player"
                  aria-label={`Open profile for ${award.personaName}`}>
                <div className="season-card__avatar-wrap" aria-hidden={award.avatar ? "false" : "true"}>
                    {award.avatar && (
                        <Image
                            src={award.avatar}
                            alt=""
                            width={40}
                            height={40}
                            placeholder={award.avatarBlurHash ? "blur" : "empty"}
                            blurDataURL={award.avatarBlurHash || undefined}
                        />
                    )}
                </div>
                <div>
                    <p className="season-card__name">{award.personaName}</p>
                    <p className="season-card__metric">{formatAwardMetric(award)}</p>
                </div>
            </Link>
        </li>
    );
}
