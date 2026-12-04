package dev.conceptpowers;

import com.google.gson.*;
import java.math.BigDecimal;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Operator-editable numbers. Restart to apply; clients cannot choose server costs. */
final class BalanceFile {
    private static final Logger LOGGER = LoggerFactory.getLogger("conceptpowers");

    private BalanceFile() {}

    /** Upgrade untouched older numbers; operator edits win and an original backup is kept. */
    static void migrate(Path file, JsonObject current) throws Exception {
        String version=current.has("version")?current.get("version").getAsString():"0.3.0-alpha.1";
        String legacyFile=switch(version){
            case "0.3", "0.3.0-alpha.1" -> "/conceptpowers-legacy-defaults.json";
            case "0.3.0-alpha.2" -> "/conceptpowers-alpha2-defaults.json";
            case "0.3.0-alpha.3" -> "/conceptpowers-alpha3-defaults.json";
            case "0.3.0-alpha.4", "0.3.0-alpha.5", "0.3.0-alpha.6", "0.3.0-alpha.7" -> "/conceptpowers-alpha4-defaults.json";
            case "0.3.0-alpha.8" -> "/conceptpowers-alpha8-defaults.json";
            default -> null;
        };
        if (legacyFile == null && !version.equals("0.3.0-alpha.9")) return;
        // Older files specified a base damage with a hidden 40% bonus, including operator overrides.
        convertChargeDamage(current);
        if (legacyFile != null) {
            try (var old = BalanceFile.class.getResourceAsStream(legacyFile);
                 var next = BalanceFile.class.getResourceAsStream("/conceptpowers-defaults.json")) {
                if (old == null || next == null) throw new IllegalStateException("missing migration defaults");
                JsonObject legacy = JsonParser.parseString(new String(old.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
                JsonObject fresh = JsonParser.parseString(new String(next.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
                convertChargeDamage(legacy);
                mergeDefaults(current, legacy, fresh);
            }
        }
        Path backup = file.resolveSibling(legacyFile == null ? "conceptpowers-balance.pre-alpha31.json" : "conceptpowers-balance.pre-alpha9.json");
        if (!Files.exists(backup)) Files.copy(file, backup);
        current.addProperty("version", "0.3.1-alpha.31");
        Path temp = Files.createTempFile(file.getParent(), "conceptpowers-balance-", ".tmp");
        try {
            // Preserve the operator's access permissions across the atomic replacement.
            Files.copy(file, temp, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
            Files.writeString(temp, new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(current) + "\n");
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
        LOGGER.info("Upgraded balance defaults; original saved to {}", backup);
    }
    private static void convertChargeDamage(JsonObject root) {
        JsonObject momentum = root.getAsJsonObject("momentum");
        if (momentum == null || !momentum.has("chargeMinRawDamage")) return;
        JsonArray old = momentum.getAsJsonArray("chargeMinRawDamage");
        if (old.size() != 5) throw new IllegalArgumentException("chargeMinRawDamage must have five entries");
        JsonArray actualDamage = new JsonArray();
        for (JsonElement value : old) {
            BigDecimal damage = value.getAsBigDecimal().multiply(BigDecimal.valueOf(1.4));
            if (damage.signum() < 0 || !Double.isFinite(damage.doubleValue())) throw new IllegalArgumentException("chargeMinRawDamage");
            actualDamage.add(damage.stripTrailingZeros());
        }
        momentum.add("chargeMinRawDamage", actualDamage);
    }
    private static void mergeDefaults(JsonObject current,JsonObject legacy,JsonObject fresh){
        for(var entry:fresh.entrySet()){
            String key=entry.getKey();if(key.equals("version"))continue;
            if(!current.has(key)){current.add(key,entry.getValue().deepCopy());continue;}
            if(entry.getValue().isJsonObject()&&current.get(key).isJsonObject()){
                mergeDefaults(current.getAsJsonObject(key),legacy.has(key)&&legacy.get(key).isJsonObject()?legacy.getAsJsonObject(key):new JsonObject(),entry.getValue().getAsJsonObject());
            }else if(legacy.has(key)&&current.get(key).equals(legacy.get(key)))current.add(key,entry.getValue().deepCopy());
        }
    }
    private static void array(JsonObject o,String key,double[] destination,Map<double[],double[]> pending){
        if(!o.has(key))return;JsonArray a=o.getAsJsonArray(key);
        if(a.size()!=5)throw new IllegalArgumentException(key+" must have five entries");
        double[] values=new double[5];for(int i=0;i<5;i++){values[i]=a.get(i).getAsDouble();if(!Double.isFinite(values[i])||values[i]<0)throw new IllegalArgumentException(key);}
        pending.put(destination,values);
    }
    private static void integers(JsonObject o,String key,int[] destination,Map<int[],int[]> pending,int minimum){
        if(!o.has(key))return;JsonArray a=o.getAsJsonArray(key);
        if(a.size()!=5)throw new IllegalArgumentException(key+" must have five entries");
        int[] values=new int[5];for(int i=0;i<5;i++){double n=a.get(i).getAsDouble();if(!Double.isFinite(n)||n<minimum||n>10000||n!=(int)n)throw new IllegalArgumentException(key);values[i]=(int)n;}
        pending.put(destination,values);
    }
    private static double number(JsonObject o,String key,double fallback,double min,double max){
        if(!o.has(key))return fallback;double n=o.get(key).getAsDouble();
        if(!Double.isFinite(n)||n<min||n>max)throw new IllegalArgumentException(key);return n;
    }
    private static long[] experienceThresholds(JsonObject root){
        if(!root.has("progression"))return Balance.XP.clone();
        JsonObject progression=root.getAsJsonObject("progression");
        if(!progression.has("lifetimeXpThresholds"))return Balance.XP.clone();
        JsonArray values=progression.getAsJsonArray("lifetimeXpThresholds");
        if(values.size()!=5)throw new IllegalArgumentException("lifetimeXpThresholds must have five entries");
        long[] thresholds=new long[5];
        for(int i=0;i<5;i++){
            JsonElement value=values.get(i);
            if(!value.isJsonPrimitive()||!value.getAsJsonPrimitive().isNumber())throw new IllegalArgumentException("lifetimeXpThresholds must contain integers");
            // Parse exactly: double would round Long.MAX_VALUE and could silently accept an overflow.
            try{thresholds[i]=value.getAsBigDecimal().longValueExact();}
            catch(ArithmeticException ex){throw new IllegalArgumentException("lifetimeXpThresholds must fit nonnegative long integers",ex);}
            if(thresholds[i]<0||(i==0&&thresholds[i]!=0)||(i>0&&thresholds[i]<=thresholds[i-1]))
                throw new IllegalArgumentException("lifetimeXpThresholds must start at zero and strictly increase");
        }
        return thresholds;
    }
    static void load(Path configDirectory) {
        try{
            Path file = configDirectory.resolve("conceptpowers-balance.json");
            if(!Files.exists(file)){
                Files.createDirectories(file.getParent());
                try(var in=BalanceFile.class.getResourceAsStream("/conceptpowers-defaults.json")){if(in==null)throw new IllegalStateException("missing defaults");Files.copy(in,file);}
            }
            JsonObject root=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            migrate(file,root);
            apply(root);
        }catch(Exception ex){LOGGER.warn("Could not load balance configuration; keeping defaults",ex);}
    }
    /** Parse every field before publishing any values, including progression. */
    static void apply(JsonObject root){
            long[] thresholds=experienceThresholds(root);
            Map<double[],double[]> pending=new LinkedHashMap<>();
            Map<int[],int[]> integerPending=new LinkedHashMap<>();
            JsonObject resource=root.getAsJsonObject("resource"),m=root.getAsJsonObject("momentum"),r=root.getAsJsonObject("restoration"),e=root.getAsJsonObject("explosion");
            array(resource,"capacity",Balance.CAPACITY,pending);array(resource,"recoveryPerSec",Balance.REGEN,pending);array(resource,"mediumRangeBlocks",Balance.RANGE,pending);
            array(m,"lightMana",Balance.LIGHT_COST,pending);array(m,"lightDeltaSpeed",Balance.LIGHT_DELTA,pending);array(m,"lightSpeedLimit",Balance.LIGHT_CAP,pending);
            array(m,"strongMana",Balance.STRONG_COST,pending);array(m,"strongDeltaSpeed",Balance.STRONG_DELTA,pending);array(m,"activeSpeedLimit",Balance.STRONG_CAP,pending);
            array(m,"manualImpulseIntervalSec",Balance.IMPULSE_INTERVAL,pending);array(m,"impactDamageCap",Balance.IMPACT_CAP,pending);array(m,"flightSpeed",Balance.FLIGHT_SPEED,pending);
            array(m,"playerCollisionReductionFraction",Balance.IMPACT_PLAYER_REDUCTION,pending);array(m,"dashFallReductionFraction",Balance.DASH_FALL_REDUCTION,pending);
            array(m,"chargeExtraSpeed",Balance.CHARGE_DELTA_SPEED,pending);array(m,"chargeMinRawDamage",Balance.CHARGE_MIN_DAMAGE,pending);
            array(m,"chargeShatterRadius",Balance.CHARGE_SHATTER_RADIUS,pending);array(m,"chargeExtraMana",Balance.CHARGE_EXTRA_MANA,pending);
            integers(m,"chargeMaxExtraTicks",Balance.CHARGE_EXTRA_TICKS,integerPending,1);integers(m,"chargeMaxBrokenBlocks",Balance.CHARGE_SHATTER_BUDGET,integerPending,0);
            array(r,"healthFullManaFraction",Balance.HEALTH_FRACTION,pending);array(r,"positionRangeBlocks",Balance.POSITION_RANGE,pending);array(e,"resistanceFraction",Balance.BLAST_RESISTANCE,pending);
            String[] modes={"instant","short","long","self"};
            for(int i=0;i<4;i++){var b=e.getAsJsonObject(modes[i]);array(b,"mana",Balance.BLAST_COST[i],pending);array(b,"damage",Balance.BLAST_DAMAGE[i],pending);array(b,"radius",Balance.BLAST_RADIUS[i],pending);array(b,"terrainPower",Balance.BLAST_TERRAIN[i],pending);array(b,"terrainRadius",Balance.TERRAIN_RADIUS[i],pending);}
            double positionBase=r.get("positionBaseMana").getAsDouble();
            if(!Double.isFinite(positionBase)||positionBase<0)throw new IllegalArgumentException("positionBaseMana");
            double positionPerBlock=r.get("positionManaPer2Blocks").getAsDouble()/2;
            double hunger=r.get("hungerFullFractionMana").getAsDouble();
            if(!Double.isFinite(positionPerBlock)||positionPerBlock<0||!Double.isFinite(hunger)||hunger<0)throw new IllegalArgumentException("restore cost");
            for(double capacity:pending.getOrDefault(Balance.CAPACITY,Balance.CAPACITY))if(capacity<=0)throw new IllegalArgumentException("capacity must be positive");
            for(double resistance:pending.getOrDefault(Balance.BLAST_RESISTANCE,Balance.BLAST_RESISTANCE))if(resistance>1)throw new IllegalArgumentException("resistanceFraction must be at most 1");
            for(double[] fractions:new double[][]{Balance.IMPACT_PLAYER_REDUCTION,Balance.DASH_FALL_REDUCTION})for(double n:pending.getOrDefault(fractions,fractions))if(n>1)throw new IllegalArgumentException("damage reduction must be at most 1");
            double impactSlope=number(m,"impactDamageSlope",Balance.IMPACT_SLOPE,0,10);
            double arrowSpeed=number(e,"netheriteArrowSpeedMultiplier",Balance.NETHERITE_ARROW_SPEED,.1,4);
            double chargeSpeed=number(m,"chargedProjectileSpeedLimit",Balance.CHARGE_SPEED_LIMIT,20,300);
            pending.forEach((dst,src)->System.arraycopy(src,0,dst,0,5));Balance.POSITION_BASE=positionBase;Balance.POSITION_PER_BLOCK=positionPerBlock;Balance.HUNGER_COST=hunger;
            integerPending.forEach((dst,src)->System.arraycopy(src,0,dst,0,5));Balance.IMPACT_SLOPE=impactSlope;Balance.NETHERITE_ARROW_SPEED=arrowSpeed;Balance.CHARGE_SPEED_LIMIT=chargeSpeed;
            System.arraycopy(thresholds,0,Balance.XP,0,5);
    }
}
