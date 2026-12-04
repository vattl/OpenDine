package com.lanf.service;
import com.lanf.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.io.*;
import java.lang.reflect.Field;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Explicit two-process persistence probe across an owned MySQL graceful restart.
 * No historical source replay; the same final application classes run both phases.
 */
public class MemberPrivateRestartVerificationTest extends MemberPrivateRecordMySqlTest {
    @Override @BeforeEach void recreateFixtureTables() throws Exception {
        String phase=System.getenv("WI128_RESTART_PHASE");
        assertTrue("seed".equals(phase)||"resume".equals(phase),"explicit restart phase required");
        if("seed".equals(phase)) super.recreateFixtureTables();
    }
    @Test void persistedMergeReplaysAcrossOwnedDatabaseRestart() throws Exception {
        Field f=MemberPrivateRecordMySqlTest.class.getDeclaredField("mergeService");f.setAccessible(true);
        IMemberMergeService merges=(IMemberMergeService)f.get(null);
        f=MemberPrivateRecordMySqlTest.class.getDeclaredField("userService");f.setAccessible(true);
        IUserService users=(IUserService)f.get(null);
        Path state=Paths.get(System.getenv("WI124_MEMBER_RESTART_STATE"));
        if("seed".equals(System.getenv("WI128_RESTART_PHASE"))) {
            User[] p=ReflectionTestUtils.invokeMethod(this,"pair");
            List<Map<String,Object>> privateBefore=ReflectionTestUtils.invokeMethod(this,"privateRows");
            merges.mergeUsers(p[0].getId(),p[1].getId(),"HQ_VERIFIED_OPERATOR","persisted restart probe");
            ReflectionTestUtils.invokeMethod(this,"assertPrivate",privateBefore);
            List<Map<String,Object>> snapshot=ReflectionTestUtils.invokeMethod(this,"allRows");
            try(ObjectOutputStream out=new ObjectOutputStream(Files.newOutputStream(state,StandardOpenOption.CREATE_NEW))) {out.writeObject(snapshot);}
            System.out.println("WI128_RESTART_SEED: committed merge and original private owners persisted");
        } else {
            List<Map<String,Object>> expected;
            try(ObjectInputStream in=new ObjectInputStream(Files.newInputStream(state))) {expected=(List<Map<String,Object>>)in.readObject();}
            assertEquals(expected,ReflectionTestUtils.invokeMethod(this,"allRows"));
            User primary=users.getUserByOpenid("wx_primary"),secondary=users.getUserByOpenid("wx_secondary");
            assertNotEquals(primary.getId(),secondary.getId());
            assertEquals(0,merges.mergeUsers(primary.getId(),secondary.getId(),"HQ","persisted replay").getTransferredOrdersCount());
            assertEquals(expected,ReflectionTestUtils.invokeMethod(this,"allRows"));
            ReflectionTestUtils.invokeMethod(this,"assertPrivate",expected.subList(0,6));
            System.out.println("WI128_RESTART_RESUME: exact SQL rows unchanged and replay idempotent after owned server restart");
        }
    }
}
