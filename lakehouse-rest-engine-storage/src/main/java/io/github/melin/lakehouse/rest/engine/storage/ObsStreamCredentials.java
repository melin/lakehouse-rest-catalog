package io.github.melin.lakehouse.rest.engine.storage;

import com.obs.services.BasicObsCredentialsProvider;
import com.obs.services.IObsCredentialsProvider;
import com.obs.services.model.ISecurityKey;

public final class ObsStreamCredentials implements IObsCredentialsProvider {
    private final RenewingKeys keys = RenewingKeys.current();

    @Override
    public ISecurityKey getSecurityKey() {
        var ticket = keys.get();
        return new BasicObsCredentialsProvider(ticket.id(), ticket.secret(), ticket.token()).getSecurityKey();
    }

    @Override
    public void setSecurityKey(ISecurityKey key) {
        throw new UnsupportedOperationException("Only table credentials are accepted");
    }
}
