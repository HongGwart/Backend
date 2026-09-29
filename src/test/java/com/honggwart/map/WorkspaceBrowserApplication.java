package com.honggwart.map;

import com.honggwart.map.config.TestcontainersConfig;
import org.springframework.boot.SpringApplication;

/** Local browser QA uses fresh disposable containers, never the configured dev/prod DB. */
public class WorkspaceBrowserApplication {
    public static void main(String[] args) {
        SpringApplication.from(MapApplication::main).with(TestcontainersConfig.class)
                .run("--spring.profiles.active=test", "--server.address=127.0.0.1", "--server.port=18081",
                        "--honggwart.admin.api-key=workspace-browser-test-only");
    }
}
