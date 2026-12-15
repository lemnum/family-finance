package io.github.lemnum.finance;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

/**
 * 冒烟测试：Spring 容器能装配起来（含数据源、Flyway、健康检查接口）。
 */
@SpringBootTest
@ActiveProfiles("test")
class FamilyFinanceApplicationTests {

    @Autowired
    private ApplicationContext context;

    @Test
    void contextLoads() {
        assertThat(context.containsBean("healthController")).isTrue();
        assertThat(context.containsBean("dataSource")).isTrue();
    }
}
