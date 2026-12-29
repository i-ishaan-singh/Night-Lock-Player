package com.nightlock.player;

import android.app.Activity;
import android.widget.Toast;

import com.android.billingclient.api.AcknowledgePurchaseParams;
import com.android.billingclient.api.BillingClient;
import com.android.billingclient.api.BillingClientStateListener;
import com.android.billingclient.api.BillingFlowParams;
import com.android.billingclient.api.BillingResult;
import com.android.billingclient.api.PendingPurchasesParams;
import com.android.billingclient.api.ProductDetails;
import com.android.billingclient.api.Purchase;
import com.android.billingclient.api.QueryProductDetailsParams;
import com.android.billingclient.api.QueryPurchasesParams;

import java.util.Collections;
import java.util.List;

/** The one-time in-app purchase that removes ads. The product must exist in Play Console. */
final class Upgrade {
    static final String PRODUCT = "full_version";

    private final Activity activity;
    private final Runnable onChange;
    private final BillingClient client;
    private ProductDetails product;

    /** onChange runs on the main thread when the price arrives or ownership changes. */
    Upgrade(Activity activity, Runnable onChange) {
        this.activity = activity;
        this.onChange = onChange;
        client = BillingClient.newBuilder(activity)
                .setListener((result, purchases) -> {
                    if (ok(result) && purchases != null) {
                        activity.runOnUiThread(() -> found(purchases, false));
                    }
                })
                .enablePendingPurchases(PendingPurchasesParams.newBuilder()
                        .enableOneTimeProducts().build())
                .enableAutoServiceReconnection()
                .build();
        client.startConnection(new BillingClientStateListener() {
            @Override
            public void onBillingSetupFinished(BillingResult result) {
                if (!ok(result)) return;
                refresh();
                loadProduct();
            }

            @Override
            public void onBillingServiceDisconnected() {
                // Reconnects by itself on the next request.
            }
        });
    }

    private static boolean ok(BillingResult r) {
        return r.getResponseCode() == BillingClient.BillingResponseCode.OK;
    }

    /** The price in the buyer's currency, or null while unknown. */
    String price() {
        ProductDetails.OneTimePurchaseOfferDetails offer =
                product == null ? null : product.getOneTimePurchaseOfferDetails();
        return offer == null ? null : offer.getFormattedPrice();
    }

    /** Checks ownership again, which also catches refunds and purchases on another phone. */
    void refresh() {
        if (!client.isReady()) return;
        client.queryPurchasesAsync(QueryPurchasesParams.newBuilder()
                .setProductType(BillingClient.ProductType.INAPP).build(), (result, purchases) -> {
            if (ok(result)) activity.runOnUiThread(() -> found(purchases, true));
        });
    }

    private void loadProduct() {
        client.queryProductDetailsAsync(QueryProductDetailsParams.newBuilder()
                .setProductList(Collections.singletonList(
                        QueryProductDetailsParams.Product.newBuilder()
                                .setProductId(PRODUCT)
                                .setProductType(BillingClient.ProductType.INAPP).build()))
                .build(), (result, details) -> {
            if (!ok(result) || details.getProductDetailsList().isEmpty()) return;
            activity.runOnUiThread(() -> {
                product = details.getProductDetailsList().get(0);
                onChange.run();
            });
        });
    }

    void buy() {
        if (product == null) {
            if (client.isReady()) loadProduct();
            Toast.makeText(activity, R.string.shop_unavailable, Toast.LENGTH_LONG).show();
            return;
        }
        client.launchBillingFlow(activity, BillingFlowParams.newBuilder()
                .setProductDetailsParamsList(Collections.singletonList(
                        BillingFlowParams.ProductDetailsParams.newBuilder()
                                .setProductDetails(product).build()))
                .build());
    }

    /** complete: the list holds everything owned, so a missing purchase means not owned. */
    private void found(List<Purchase> purchases, boolean complete) {
        boolean owned = false;
        for (Purchase p : purchases) {
            if (!p.getProducts().contains(PRODUCT)) continue;
            if (p.getPurchaseState() == Purchase.PurchaseState.PURCHASED) {
                owned = true;
                // Google refunds purchases that are not acknowledged within three days.
                if (!p.isAcknowledged()) {
                    client.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder()
                            .setPurchaseToken(p.getPurchaseToken()).build(), r -> { });
                }
            } else if (!complete) {
                Toast.makeText(activity, R.string.purchase_pending, Toast.LENGTH_LONG).show();
            }
        }
        Access access = new Access(activity);
        if (owned == access.owned() || (!owned && !complete)) return;
        access.setOwned(owned);
        onChange.run();
    }

    void close() {
        client.endConnection();
    }
}
