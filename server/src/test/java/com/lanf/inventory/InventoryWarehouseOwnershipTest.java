package com.lanf.inventory;

import com.lanf.common.ApiException;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.*;

/** Existing supported service commands through the inherited real SQL transaction proxy. */
class InventoryWarehouseOwnershipTest extends InventoryTransferConservationTest {
    Map<String,Object> edit(String entity) { Map<String,Object>b=new HashMap<>();b.put("name","renamed");b.put("legalEntity",entity);return b; }
    @Test void stockPreventsOwnershipReassignment() {
        assertThrows(ApiException.class,()->service.updateWarehouse(108,10801L,edit("other"),7),"Existing stock cannot change owner through warehouse metadata");
        assertEquals("same",jdbc.queryForObject("SELECT legal_entity FROM t_inventory_warehouse WHERE id=10801",String.class));
    }
    @Test void inFlightTargetCannotChangeEntityBeforeReceipt() {
        long id=create("4");
        assertThrows(ApiException.class,()->service.updateWarehouse(108,10802L,edit("other"),7),"In-flight destination ownership cannot change");
        service.receiveTransfer(108,id,7);assertEquals(0,new BigDecimal("4").compareTo(destination()));
    }
    @Test void existingMismatchedTargetReceiptFailsWithoutWrites() {
        long id=create("4");jdbc.update("UPDATE t_inventory_warehouse SET legal_entity='other' WHERE id=10802");
        ApiException e=assertThrows(ApiException.class,()->service.receiveTransfer(108,id,7));assertEquals("TRANSFER_LEGAL_ENTITY_MISMATCH",e.getErrorCode());
        assertEquals(0,BigDecimal.ZERO.compareTo(destination()));assertEquals("IN_TRANSIT",jdbc.queryForObject("SELECT status FROM t_inventory_transfer WHERE id=?",String.class,id));
    }
    @Test void existingMismatchedSourceReceiptFailsWithoutWrites() {
        long id=create("4");jdbc.update("UPDATE t_inventory_warehouse SET legal_entity='other' WHERE id=10801");
        assertThrows(ApiException.class,()->service.receiveTransfer(108,id,7));assertEquals(0,BigDecimal.ZERO.compareTo(destination()));
    }
    @Test void existingForeignWarehouseReceiptFailsWithoutWrites() {
        long id=create("4");jdbc.update("UPDATE t_inventory_warehouse SET shop_id=109 WHERE id=10802");
        try {assertThrows(ApiException.class,()->service.receiveTransfer(108,id,7));assertEquals(0,BigDecimal.ZERO.compareTo(destination()));}
        finally {jdbc.update("UPDATE t_inventory_warehouse SET shop_id=108 WHERE id=10802");}
    }
    @Test void emptyWarehouseOwnershipAndNormalMetadataRemainEditable() {
        assertEquals("other",service.updateWarehouse(108,10802L,edit("other"),7).get("legalEntity"));
        assertEquals("renamed",service.updateWarehouse(108,10801L,edit("same"),7).get("name"));
    }
    @Test void concurrentCreateAndEntityChangeSerialize() throws Exception {
        race(()->{try{create("4");return true;}catch(ApiException e){assertEquals("TRANSFER_LEGAL_ENTITY_MISMATCH",e.getErrorCode());return false;}},()->{try{service.updateWarehouse(108,10802L,edit("other"),7);return true;}catch(ApiException e){assertEquals("WAREHOUSE_LEGAL_ENTITY_IN_USE",e.getErrorCode());return false;}});
        int count=jdbc.queryForObject("SELECT COUNT(*) FROM t_inventory_transfer WHERE shop_id=108",Integer.class);
        String entity=jdbc.queryForObject("SELECT legal_entity FROM t_inventory_warehouse WHERE id=10802",String.class);
        assertFalse(count>0&&"other".equals(entity),"Creation and entity mutation must have one serial legal outcome");
    }
    @Test void concurrentReceiveAndEntityChangeSerialize() throws Exception {
        long id=create("4");
        List<Boolean> outcomes=race(()->{service.receiveTransfer(108,id,7);return true;},()->{try{service.updateWarehouse(108,10802L,edit("other"),7);return true;}catch(ApiException e){assertEquals("WAREHOUSE_LEGAL_ENTITY_IN_USE",e.getErrorCode());return false;}});
        assertFalse(outcomes.get(1),"Ownership mutation must fail regardless of receipt race order");
        assertEquals("same",jdbc.queryForObject("SELECT legal_entity FROM t_inventory_warehouse WHERE id=10802",String.class));assertEquals(0,new BigDecimal("4").compareTo(destination()));
    }
}
