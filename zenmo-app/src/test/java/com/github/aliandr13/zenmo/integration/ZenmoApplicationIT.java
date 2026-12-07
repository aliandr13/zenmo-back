package com.github.aliandr13.zenmo.integration;

import com.github.aliandr13.zenmo.support.PostgresTestcontainer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.context.ImportTestcontainers;

@SpringBootTest
@ImportTestcontainers(PostgresTestcontainer.class)
class ZenmoApplicationIT {

    @Test
    void contextLoads() {
    }

}
