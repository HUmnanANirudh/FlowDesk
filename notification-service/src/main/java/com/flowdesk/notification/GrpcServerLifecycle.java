package com.flowdesk.notification;

import io.grpc.Server;
import io.grpc.ServerBuilder;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/** Starts/stops the gRPC server together with the Spring context. */
@Component
public class GrpcServerLifecycle implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(GrpcServerLifecycle.class);

    private final NotificationGrpcService service;
    private final int port;
    private Server server;

    public GrpcServerLifecycle(NotificationGrpcService service,
                               @Value("${notification.grpc.port:9090}") int port) {
        this.service = service;
        this.port = port;
    }

    @Override
    public void start() {
        try {
            server = ServerBuilder.forPort(port).addService(service).build().start();
            log.info("gRPC server listening on port {}", server.getPort());
            // gRPC's own threads are daemons and this app has no web server, so without a
            // non-daemon thread the JVM would exit as soon as startup finishes.
            Thread keepAlive = new Thread(this::awaitTermination, "grpc-await-termination");
            keepAlive.setDaemon(false);
            keepAlive.start();
        } catch (IOException e) {
            throw new IllegalStateException("Could not start gRPC server on port " + port, e);
        }
    }

    private void awaitTermination() {
        try {
            server.awaitTermination();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void stop() {
        if (server == null) {
            return;
        }
        server.shutdown();
        try {
            if (!server.awaitTermination(5, TimeUnit.SECONDS)) {
                server.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            server.shutdownNow();
        }
    }

    @Override
    public boolean isRunning() {
        return server != null && !server.isShutdown();
    }

    /** Actual bound port (useful when configured as 0 in tests). */
    public int getPort() {
        return server.getPort();
    }
}
