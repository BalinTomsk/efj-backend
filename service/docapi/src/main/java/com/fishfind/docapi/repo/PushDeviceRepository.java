package com.fishfind.docapi.repo;

/** The phones that get a signed-in user's push alerts ({@code dbo.push_device}, 1.71.0): FCM registration tokens. */
public interface PushDeviceRepository {

    /** {@code sp_push_device_set} results. */
    int REGISTERED = 1;
    int INVALID = -2;
    int NO_ACCOUNT = -3;

    /** Registers {@code token} for the account, taking it from any other account; one of the results above. */
    int set(String userId, String token);

    /** Removes {@code token} from the account; harmless when the account does not have it. */
    void remove(String userId, String token);
}
