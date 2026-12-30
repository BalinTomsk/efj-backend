package com.fishfind.docapi.push;

import java.util.List;

/**
 * One story to tell one account about, claimed from {@code dbo.sp_push_delivery_claim}.
 *
 * @param about  the followed water body or fish the story names
 * @param tokens the FCM tokens of the account's phones; never log them
 */
public record PushDelivery(String newsId, String userId, String about, List<String> tokens) {

    /** Without the tokens, so that no log line can show one. */
    @Override
    public String toString() {
        return "PushDelivery[newsId=" + newsId + ", userId=" + userId + ", phones=" + tokens.size() + "]";
    }
}
