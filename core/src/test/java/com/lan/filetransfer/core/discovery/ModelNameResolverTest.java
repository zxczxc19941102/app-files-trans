package com.lan.filetransfer.core.discovery;
import org.junit.Test;
import static org.junit.Assert.*;
public class ModelNameResolverTest {
 @Test public void exactPartialAndUnknownAreClearlySeparated(){ModelNameResolver r=new ModelNameResolver();ModelNameResolver.ModelInfo exact=r.resolve(14,"HUAWEI Mate 60 Pro","id1234","");assertEquals(ModelNameResolver.Confidence.MODEL_GUESS_EXACT_NAME,exact.confidence);assertNull(exact.certModel);ModelNameResolver.ModelInfo partial=r.resolve(14,"User nova 14 Ultra","id1234","");assertEquals(ModelNameResolver.Confidence.MODEL_HINT_PARTIAL_NAME,partial.confidence);assertTrue(partial.subtitle.contains("nova 14 Ultra"));ModelNameResolver.ModelInfo unknown=r.resolve(14,"p3p_51","AABB1234","");assertEquals(ModelNameResolver.Confidence.MODEL_UNKNOWN_CUSTOM_NAME,unknown.confidence);assertTrue(unknown.subtitle.contains("1234"));assertFalse(unknown.displayTitle.contains("Mate"));}
 @Test public void tabletAndComputerNeverBecomePhone(){ModelNameResolver r=new ModelNameResolver();assertEquals(ModelNameResolver.Category.TABLET,r.resolve(17,"HUAWEI MatePad Pro","id","").category);ModelNameResolver.ModelInfo pc=r.resolve(12,"anything","id","x,osType:2,y");assertEquals(ModelNameResolver.Category.COMPUTER,pc.category);assertFalse(pc.subtypeHint.isEmpty());}
 @Test public void modelDictionaryHasAtLeastSixtyNames(){assertTrue(ModelNameResolver.marketNames().size()>=60);}
}
