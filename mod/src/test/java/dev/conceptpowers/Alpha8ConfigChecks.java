package dev.conceptpowers;

import com.google.gson.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Arrays;

/** Real config migration and atomic parsing checks; no game process is needed. */
public final class Alpha8ConfigChecks {
    private static void require(boolean condition,String message){
        if(!condition)throw new AssertionError(message);
    }
    private static JsonObject resource(String name)throws Exception{
        try(var input=Alpha8ConfigChecks.class.getResourceAsStream("/"+name)){
            if(input==null)throw new AssertionError("Missing "+name);
            return JsonParser.parseString(new String(input.readAllBytes(),StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
    private static void thresholds(JsonObject config,String values){
        config.getAsJsonObject("progression").add("lifetimeXpThresholds",JsonParser.parseString(values));
    }
    public static void main(String[] args)throws Exception{
        JsonObject fresh=resource("conceptpowers-defaults.json"),alpha4=resource("conceptpowers-alpha4-defaults.json");
        JsonArray expectedXp=fresh.getAsJsonObject("progression").getAsJsonArray("lifetimeXpThresholds");
        JsonArray expectedDamage=fresh.getAsJsonObject("explosion").getAsJsonObject("instant").getAsJsonArray("damage");
        double[] expectedFullDamage = {16.8, 30.8, 56, 98, 168};
        for(int i=0;i<5;i++){
            require(Balance.CHARGE_MIN_DAMAGE[i] == expectedFullDamage[i]
                && fresh.getAsJsonObject("momentum").getAsJsonArray("chargeMinRawDamage").get(i).getAsDouble() == expectedFullDamage[i],
                "Java and JSON must use the effective full strong overdraw damage");
            require(Balance.XP[i]==expectedXp.get(i).getAsLong(),"Java and JSON default XP differ");
            require(Balance.BLAST_DAMAGE[0][i]==expectedDamage.get(i).getAsDouble(),"Java and JSON default instant damage differ");
        }
        Path ownerConfig = Files.createTempDirectory("conceptpowers-config-path-").resolve("config");
        BalanceFile.load(ownerConfig);
        Path installed = ownerConfig.resolve("conceptpowers-balance.json");
        require(JsonParser.parseString(Files.readString(installed)).equals(fresh), "defaults not installed in loader's directory");
        JsonObject customized = fresh.deepCopy();
        thresholds(customized, "[0,1,2,3,4]");
        Files.writeString(installed, customized.toString());
        BalanceFile.load(ownerConfig);
        require(Balance.XP[4] == 4 && Files.readString(installed).equals(customized.toString()),
            "loader's existing configuration was not retained and applied");
        BalanceFile.apply(fresh);
        for(int version=4;version<=8;version++){
            JsonObject baseline=version==8?resource("conceptpowers-alpha8-defaults.json"):alpha4;
            JsonObject old=baseline.deepCopy();old.addProperty("version","0.3.0-alpha."+version);
            Path folder=Files.createTempDirectory("conceptpowers-alpha8-check-"),file=folder.resolve("conceptpowers-balance.json");
            String original=old.toString();Files.writeString(file,original);
            Path earlierBackup=folder.resolve("conceptpowers-balance.pre-alpha4.json");
            Files.writeString(earlierBackup,"Earlier operator backup");
            Path alpha8Backup=folder.resolve("conceptpowers-balance.pre-alpha8.json");
            Files.writeString(alpha8Backup,"Earlier alpha8 backup");
            BalanceFile.migrate(file,old);
            require(Files.readString(alpha8Backup).equals("Earlier alpha8 backup"),"alpha8 backup overwritten");
            require(old.equals(fresh),"untouched alpha"+version+" did not fully migrate");
            Path backup=folder.resolve("conceptpowers-balance.pre-alpha9.json");
            require(Files.readString(backup).equals(original),"backup is not exact");
            require(Files.readString(earlierBackup).equals("Earlier operator backup"),"earlier backup overwritten");
            String saved=Files.readString(file);BalanceFile.migrate(file,old);
            require(Files.readString(file).equals(saved),"migration is not idempotent");

            JsonObject custom=baseline.deepCopy();
            custom.addProperty("version","0.3.0-alpha."+version);
            custom.getAsJsonObject("explosion").getAsJsonObject("instant").getAsJsonArray("damage").set(2,new JsonPrimitive(77));
            JsonElement damage=custom.getAsJsonObject("explosion").getAsJsonObject("instant").get("damage").deepCopy();
            custom.add("progression",JsonParser.parseString("{\"lifetimeXpThresholds\":[0,10,20,30,40]}"));
            custom.addProperty("operatorExtra","keep me");
            Files.writeString(file,custom.toString());BalanceFile.migrate(file,custom);
            require(custom.getAsJsonObject("explosion").getAsJsonObject("instant").get("damage").equals(damage),"custom instant damage overwritten");
            require(custom.getAsJsonObject("progression").getAsJsonArray("lifetimeXpThresholds").get(4).getAsLong()==40,"custom progression overwritten");
            require(custom.get("operatorExtra").getAsString().equals("keep me"),"operator field dropped");
            require(Files.readString(backup).equals(original),"existing backup overwritten");
        }
        // Public Beta 3 and local Alpha 30 both emitted the alpha.9 balance schema.
        JsonObject oldConfig = fresh.deepCopy();
        oldConfig.addProperty("version", "0.3.0-alpha.9");
        oldConfig.getAsJsonObject("momentum").add("chargeMinRawDamage", JsonParser.parseString("[0,22,40.5,70,150]"));
        Path file9 = Files.createTempDirectory("conceptpowers-damage-config-").resolve("conceptpowers-balance.json");
        String oldText = oldConfig.toString();
        Files.writeString(file9, oldText);
        BalanceFile.migrate(file9, oldConfig);
        JsonArray converted = oldConfig.getAsJsonObject("momentum").getAsJsonArray("chargeMinRawDamage");
        require(converted.equals(JsonParser.parseString("[0,30.8,56.7,98,210]")), "effective custom damage not preserved");
        require(Files.readString(file9.resolveSibling("conceptpowers-balance.pre-alpha31.json")).equals(oldText), "alpha9 backup");
        BalanceFile.apply(oldConfig);
        require(Balance.CHARGE_MIN_DAMAGE[4] == 210, "migrated damage must be the exact effective full damage");
        String migratedText = Files.readString(file9);
        BalanceFile.migrate(file9, oldConfig);
        require(Files.readString(file9).equals(migratedText), "custom damage must only be converted once");
        // Old releases also accepted the shorthand version and unversioned files.
        for(boolean versionPresent:new boolean[]{false,true}){
            JsonObject old=resource("conceptpowers-legacy-defaults.json");
            if(versionPresent)old.addProperty("version","0.3");else old.remove("version");
            Path file=Files.createTempDirectory("conceptpowers-legacy-alias-").resolve("conceptpowers-balance.json");
            Files.writeString(file,old.toString());BalanceFile.migrate(file,old);
            require(old.get("version").equals(fresh.get("version")),"legacy alias did not migrate");
        }
        BalanceFile.apply(fresh);
        long[] originalXp=Balance.XP.clone();double[] originalCapacity=Balance.CAPACITY.clone();
        double[] originalDamage=Balance.BLAST_DAMAGE[0].clone();double originalPosition=Balance.POSITION_BASE;
        for(int i=0;i<5;i++)require(Balance.XP[i]==expectedXp.get(i).getAsLong(),"configured XP not applied");
        String[] invalid={"[0,1,2,3]","[1,2,3,4,5]","[0,-1,2,3,4]","[0,1,1,3,4]","[0,2,1,3,4]",
                "[0,1,2,3,4.5]","[0,1,2,3,9223372036854775808]","[0,1,2,3,1e100]",
                "[0,1,2,3,null]","[0,1,2,3,true]","[0,1,2,3,\"4\"]"};
        for(String values:invalid){
            JsonObject bad=fresh.deepCopy();thresholds(bad,values);
            bad.getAsJsonObject("resource").getAsJsonArray("capacity").set(0,new JsonPrimitive(999));
            bad.getAsJsonObject("explosion").getAsJsonObject("instant").getAsJsonArray("damage").set(0,new JsonPrimitive(999));
            try{BalanceFile.apply(bad);throw new AssertionError("Accepted invalid XP: "+values);}
            catch(IllegalArgumentException expected){}
            require(Arrays.equals(Balance.XP,originalXp)&&Arrays.equals(Balance.CAPACITY,originalCapacity)
                    &&Arrays.equals(Balance.BLAST_DAMAGE[0],originalDamage)&&Balance.POSITION_BASE==originalPosition,"invalid XP partially applied config");
        }
        JsonObject lateInvalid=fresh.deepCopy();thresholds(lateInvalid,"[0,1,2,3,4]");
        lateInvalid.getAsJsonObject("momentum").addProperty("chargedProjectileSpeedLimit",301);
        try{BalanceFile.apply(lateInvalid);throw new AssertionError("Accepted invalid speed limit");}
        catch(IllegalArgumentException expected){}
        require(Arrays.equals(Balance.XP,originalXp),"XP applied before later validation finished");
        JsonObject boundary=fresh.deepCopy();thresholds(boundary,"[0,1,2,3,9223372036854775807]");
        BalanceFile.apply(boundary);require(Balance.XP[4]==Long.MAX_VALUE,"long maximum lost precision");
        BalanceFile.apply(fresh);
        JsonObject oldMomentum = alpha4.getAsJsonObject("momentum").deepCopy();
        oldMomentum.add("chargeMinRawDamage", fresh.getAsJsonObject("momentum").get("chargeMinRawDamage"));
        require(oldMomentum.equals(fresh.get("momentum")), "unrelated momentum balance changed");
        for(String section:new String[]{"resource","restoration"})
            require(alpha4.get(section).equals(fresh.get(section)),"unrelated balance changed: "+section);
        JsonObject oldExplosion=alpha4.getAsJsonObject("explosion").deepCopy(),newExplosion=fresh.getAsJsonObject("explosion").deepCopy();
        oldExplosion.getAsJsonObject("instant").remove("damage");newExplosion.getAsJsonObject("instant").remove("damage");
        require(oldExplosion.equals(newExplosion),"explosion changes exceed instant damage");
        System.out.println("PASS: alpha4/5/6/7/8 and legacy aliases migrate, exact preserved backups, operator overrides, exact XP validation and atomic apply");
    }
}
