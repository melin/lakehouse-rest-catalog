package io.github.melin.lakehouse.rest.engine.storage;

import com.qcloud.cos.auth.BasicSessionCredentials;
import com.qcloud.cos.auth.COSCredentials;
import com.qcloud.cos.auth.COSCredentialsProvider;

public final class CosStreamCredentials implements COSCredentialsProvider {
    private final RenewingKeys keys = RenewingKeys.current();

    @Override
    public COSCredentials getCredentials() {
        var ticket = keys.get();
        return new BasicSessionCredentials(ticket.id(), ticket.secret(), ticket.token());
    }

    @Override
    public void refresh() {
        keys.get();
    }
}
