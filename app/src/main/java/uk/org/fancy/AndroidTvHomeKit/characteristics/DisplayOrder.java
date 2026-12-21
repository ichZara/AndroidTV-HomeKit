package uk.org.fancy.AndroidTvHomeKit.characteristics;

import android.util.Base64;
import io.github.hapjava.characteristics.BaseCharacteristic;

import javax.json.JsonString;
import javax.json.JsonValue;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public final class DisplayOrder extends BaseCharacteristic<String> {
    private final String order;

    public DisplayOrder(List<Integer> identifiers) {
        super("00000136-0000-1000-8000-0026BB765291", "tlv8", false, true, "Display Order");
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        for (int id : identifiers) {
            if (data.size() > 0) {
                data.write(0);
                data.write(0);
            }
            data.write(1);
            int size = id <= 0xff ? 1 : id <= 0xffff ? 2 : 4;
            data.write(size);
            for (int index = 0; index < size; index++) {
                data.write(id >>> (index * 8));
            }
        }
        order = Base64.encodeToString(data.toByteArray(), Base64.NO_WRAP);
    }

    @Override
    protected CompletableFuture<String> getValue() {
        return CompletableFuture.completedFuture(order);
    }

    @Override
    protected String getDefault() {
        return order;
    }

    @Override
    public String convert(JsonValue value) {
        return ((JsonString) value).getString();
    }

    @Override
    protected void setValue(String value) {
        throw new UnsupportedOperationException("Read only characteristic");
    }
}
