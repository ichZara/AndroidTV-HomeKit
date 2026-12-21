package uk.org.fancy.AndroidTvHomeKit;

import android.os.IBinder;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

public final class PhilipsStandbyPolicy {
    private PhilipsStandbyPolicy() {}

    // Runs under the Android shell's own power-management permission after ADB authorization.
    public static void main(String[] args) throws ReflectiveOperationException {
        Object binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String.class).invoke(null, "power");
        Class<?> powerInterface = Class.forName("android.os.IPowerManager");
        Object power = Class.forName("android.os.IPowerManager$Stub")
            .getMethod("asInterface", IBinder.class).invoke(null, binder);
        Method getPolicy = powerInterface.getMethod("getLowPowerStandbyPolicy");
        Object policy = getPolicy.invoke(power);
        if (policy == null) throw new IllegalStateException("No low power standby policy");

        Class<?> policyClass = policy.getClass();
        Field packagesField = policyClass.getField("exemptPackages");
        @SuppressWarnings("unchecked")
        List<String> currentPackages = (List<String>) packagesField.get(policy);
        if (currentPackages == null) throw new IllegalStateException("No standby exception list");

        String app = BuildConfig.APPLICATION_ID;
        if (currentPackages.contains(app)) return;
        List<String> newPackages = new ArrayList<>(currentPackages);
        newPackages.add(app);
        packagesField.set(policy, newPackages);
        powerInterface.getMethod("setLowPowerStandbyPolicy", policyClass).invoke(power, policy);

        Object updatedPolicy = getPolicy.invoke(power);
        @SuppressWarnings("unchecked")
        List<String> updatedPackages = (List<String>) packagesField.get(updatedPolicy);
        if (updatedPackages == null || !new HashSet<>(updatedPackages).equals(new HashSet<>(newPackages))) {
            throw new IllegalStateException("Android did not retain the standby exception");
        }
    }
}
