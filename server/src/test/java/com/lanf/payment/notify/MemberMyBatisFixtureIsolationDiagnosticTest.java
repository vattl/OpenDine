package com.lanf.payment.notify;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.lanf.entity.User;
import com.lanf.service.MemberPrivateRecordMySqlTest;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.yaml.snakeyaml.Yaml;
import java.lang.reflect.*;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

/** DIAGNOSTIC ONLY: reproduce unrelated H2 factory's default-ID metadata cache
 * contaminating a later AUTO MySQL fixture in one test JVM. Does not insert rows,
 * inject IDs, relax business assertions or certify this invalid configuration.
 */
public class MemberMyBatisFixtureIsolationDiagnosticTest {
    @Test void captureMixedFactoryCacheMismatch() throws Exception {
        assertNull(TableInfoHelper.getTableInfo(User.class),"diagnostic must start in fresh JVM");
        WechatRechargeAtomicityTest earlierH2=new WechatRechargeAtomicityTest();earlierH2.setup();
        IdType earlier=TableInfoHelper.getTableInfo(User.class).getIdType();
        assertNotEquals(IdType.AUTO,earlier,"existing H2 factory uses default generated IDs");
        Method setup=MemberPrivateRecordMySqlTest.class.getDeclaredMethod("setUpDatabaseAndMappers");setup.setAccessible(true);setup.invoke(null);
        try {
            Field field=MemberPrivateRecordMySqlTest.class.getDeclaredField("sqlSessionTemplate");field.setAccessible(true);
            SqlSessionTemplate sql=(SqlSessionTemplate)field.get(null);
            IdType intended=GlobalConfigUtils.getGlobalConfig(sql.getConfiguration()).getDbConfig().getIdType();
            TableInfo cached=TableInfoHelper.getTableInfo(User.class);
            assertEquals(IdType.AUTO,intended);
            assertEquals(earlier,cached.getIdType());assertNotEquals(intended,cached.getIdType());
            assertEquals(Integer.class,cached.getKeyType());
            Map yaml=new Yaml().load(new ClassPathResource("application.yml").getInputStream());
            Map plus=(Map)yaml.get("mybatis-plus");Map global=(Map)plus.get("global-config");Map db=(Map)global.get("db-config");
            assertEquals("auto",db.get("id-type"));
            System.out.println("WI128_IDTYPE_DIAGNOSTIC: earlier_H2="+earlier+"; configured_MySQL="+intended+"; cached_User="+cached.getIdType()+"; User_key_type="+cached.getKeyType().getName()+"; production_yaml=auto; no_rows_inserted=true");
        } finally {
            Method close=MemberPrivateRecordMySqlTest.class.getDeclaredMethod("tearDownDataSource");close.setAccessible(true);close.invoke(null);
        }
    }
}
