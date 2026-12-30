package dev.tendrils.proxy;

import com.google.inject.Inject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.proxy.ProxyServer;
import org.slf4j.Logger;

/**
 * Removes Velocity's /server command, which lets anyone try to enter any home. Players use
 * /home, /visit and /hub instead, which ask first. ci/unit.py builds this.
 */
public final class TendrilsProxy {
    private final ProxyServer proxy;
    private final Logger logger;

    @Inject
    public TendrilsProxy(ProxyServer proxy, Logger logger) {
        this.proxy = proxy;
        this.logger = logger;
    }

    @Subscribe
    public void start(ProxyInitializeEvent event) {
        proxy.getCommandManager().unregister("server");
        logger.info("Removed the /server command.");
    }
}
