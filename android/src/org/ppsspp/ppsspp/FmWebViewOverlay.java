package org.ppsspp.ppsspp;

import android.annotation.SuppressLint;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.JsResult;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * PowerPro FM Integrated WebView Overlay for PPSSPP Android.
 * Keeps PPSSPP SurfaceView alive in the same foreground Activity so Android never
 * freezes the localhost WebSocket debugger, while letting the user seamlessly switch
 * between FM Web UI (http://127.0.0.1:8000) and fullscreen 3D PPSSPP.
 */
public class FmWebViewOverlay {
	private static final String TAG = "PowerProFMOverlay";
	private static final String FM_URL = "http://127.0.0.1:8000";

	private final PpssppActivity activity;
	private final FrameLayout rootLayout;
	private final FrameLayout webContainer;
	private final WebView webView;
	private final TextView togglePill;
	private final Handler mainHandler = new Handler(Looper.getMainLooper());
	private boolean fmVisible = false;
	private boolean loadedOnce = false;

	@SuppressLint({"SetJavaScriptEnabled", "ClickableViewAccessibility"})
	public FmWebViewOverlay(PpssppActivity activity, View surfaceView) {
		this.activity = activity;

		rootLayout = new FrameLayout(activity);
		rootLayout.setLayoutParams(new FrameLayout.LayoutParams(
			ViewGroup.LayoutParams.MATCH_PARENT,
			ViewGroup.LayoutParams.MATCH_PARENT
		));

		// Layer 0: PPSSPP SurfaceView (always attached & VISIBLE so WebSocket stays alive)
		rootLayout.addView(surfaceView, new FrameLayout.LayoutParams(
			ViewGroup.LayoutParams.MATCH_PARENT,
			ViewGroup.LayoutParams.MATCH_PARENT
		));

		// Layer 1: Fullscreen FM WebView container (starts hidden so user can tap ISO once)
		webContainer = new FrameLayout(activity);
		webContainer.setBackgroundColor(Color.parseColor("#0b0e14"));
		webContainer.setVisibility(View.GONE);
		webContainer.setClickable(true);
		webContainer.setFocusable(true);

		webView = new WebView(activity);
		WebSettings ws = webView.getSettings();
		ws.setJavaScriptEnabled(true);
		ws.setDomStorageEnabled(true);
		ws.setDatabaseEnabled(true);
		ws.setAllowFileAccess(true);
		ws.setUseWideViewPort(true);
		ws.setLoadWithOverviewMode(true);
		ws.setBuiltInZoomControls(false);
		ws.setDisplayZoomControls(false);
		ws.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);

		webView.addJavascriptInterface(new PowerProBridge(), "PowerProApp");

		webView.setWebChromeClient(new WebChromeClient() {
			@Override
			public boolean onJsAlert(WebView view, String url, String message, final JsResult result) {
				new AlertDialog.Builder(activity)
					.setMessage(message)
					.setPositiveButton("확인", (d, w) -> result.confirm())
					.setOnCancelListener(d -> result.cancel())
					.show();
				return true;
			}

			@Override
			public boolean onJsConfirm(WebView view, String url, String message, final JsResult result) {
				new AlertDialog.Builder(activity)
					.setMessage(message)
					.setPositiveButton("확인", (d, w) -> result.confirm())
					.setNegativeButton("취소", (d, w) -> result.cancel())
					.setOnCancelListener(d -> result.cancel())
					.show();
				return true;
			}
		});

		webView.setWebViewClient(new WebViewClient() {
			@Override
			public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
				String url = request.getUrl().toString();
				if (url.startsWith("http://127.0.0.1") || url.startsWith("http://localhost")) {
					return false;
				}
				return false;
			}

			@Override
			public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
				if (request != null && request.isForMainFrame()) {
					showOfflineGuide();
				}
			}
		});

		webContainer.addView(webView, new FrameLayout.LayoutParams(
			ViewGroup.LayoutParams.MATCH_PARENT,
			ViewGroup.LayoutParams.MATCH_PARENT
		));

		rootLayout.addView(webContainer, new FrameLayout.LayoutParams(
			ViewGroup.LayoutParams.MATCH_PARENT,
			ViewGroup.LayoutParams.MATCH_PARENT
		));

		// Layer 2: Draggable floating toggle pill (top-right by default, clear of PPSSPP center menu)
		togglePill = createTogglePill();
		FrameLayout.LayoutParams pillLp = new FrameLayout.LayoutParams(
			ViewGroup.LayoutParams.WRAP_CONTENT,
			ViewGroup.LayoutParams.WRAP_CONTENT
		);
		pillLp.gravity = Gravity.TOP | Gravity.END;
		pillLp.topMargin = dp(10);
		pillLp.rightMargin = dp(14);
		rootLayout.addView(togglePill, pillLp);

		setupDraggablePill(togglePill);
	}

	public View getRootView() {
		return rootLayout;
	}

	private int dp(int v) {
		return (int) TypedValue.applyDimension(
			TypedValue.COMPLEX_UNIT_DIP, v, activity.getResources().getDisplayMetrics()
		);
	}

	private TextView createTogglePill() {
		TextView tv = new TextView(activity);
		tv.setText("⚾ FM");
		tv.setTextColor(Color.WHITE);
		tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
		tv.setPadding(dp(12), dp(6), dp(12), dp(6));
		GradientDrawable bg = new GradientDrawable();
		bg.setColor(Color.parseColor("#CC162032"));
		bg.setCornerRadius(dp(18));
		bg.setStroke(dp(1), Color.parseColor("#CCf0b429"));
		tv.setBackground(bg);
		tv.setElevation(dp(8));
		return tv;
	}

	@SuppressLint("ClickableViewAccessibility")
	private void setupDraggablePill(final View pill) {
		pill.setOnTouchListener(new View.OnTouchListener() {
			float dX, dY, downX, downY;
			boolean moved;

			@Override
			public boolean onTouch(View v, MotionEvent event) {
				switch (event.getActionMasked()) {
					case MotionEvent.ACTION_DOWN:
						downX = event.getRawX();
						downY = event.getRawY();
						dX = v.getX() - downX;
						dY = v.getY() - downY;
						moved = false;
						return true;
					case MotionEvent.ACTION_MOVE:
						float nx = event.getRawX();
						float ny = event.getRawY();
						if (Math.abs(nx - downX) > dp(6) || Math.abs(ny - downY) > dp(6)) {
							moved = true;
						}
						if (moved) {
							float maxX = Math.max(0, rootLayout.getWidth() - v.getWidth());
							float maxY = Math.max(0, rootLayout.getHeight() - v.getHeight());
							v.setX(Math.max(0, Math.min(maxX, nx + dX)));
							v.setY(Math.max(0, Math.min(maxY, ny + dY)));
						}
						return true;
					case MotionEvent.ACTION_UP:
						if (!moved) {
							if (fmVisible) {
								showGame();
							} else {
								showFm();
							}
						}
						return true;
				}
				return false;
			}
		});
	}

	private void showOfflineGuide() {
		String html = "<!DOCTYPE html><html><head><meta charset='utf-8'>"
			+ "<meta name='viewport' content='width=device-width,initial-scale=1'>"
			+ "<style>body{background:#0b0e14;color:#e6edf3;font-family:sans-serif;display:flex;"
			+ "align-items:center;justify-content:center;height:100vh;margin:0;text-align:center;}"
			+ ".box{max-width:420px;padding:24px;background:#161b22;border:1px solid #30363d;border-radius:12px;}"
			+ "h2{color:#f0b429;margin:0 0 12px;}p{color:#9fb0c3;font-size:14px;line-height:1.5;}"
			+ "button{margin:6px;padding:10px 18px;border:none;border-radius:8px;font-weight:bold;font-size:14px;cursor:pointer;}"
			+ ".b1{background:#238636;color:#fff;}.b2{background:#30363d;color:#e6edf3;}</style></head><body>"
			+ "<div class='box'><h2>⚾ PowerPro FM 서버 대기 중</h2>"
			+ "<p>1. <b>Termux</b>에서 <code>fm</code>을 실행해 서버를 켜주세요.<br>"
			+ "2. 서버가 켜지면 아래 <b>[다시 연결]</b>을 누르세요.</p>"
			+ "<button class='b1' onclick=\"location.href='http://127.0.0.1:8000'\">🔄 다시 연결</button>"
			+ "<button class='b2' onclick=\"window.PowerProApp.showGame()\">🎮 PPSSPP 화면으로</button>"
			+ "</div></body></html>";
		webView.loadDataWithBaseURL(FM_URL, html, "text/html", "UTF-8", null);
	}

	public void showFm() {
		mainHandler.post(() -> {
			if (!loadedOnce) {
				loadedOnce = true;
				webView.loadUrl(FM_URL);
			}
			fmVisible = true;
			webContainer.setVisibility(View.VISIBLE);
			webContainer.bringToFront();
			togglePill.bringToFront();
			togglePill.setText("🎮 3D");
		});
	}

	public void showGame() {
		mainHandler.post(() -> {
			fmVisible = false;
			webContainer.setVisibility(View.GONE);
			togglePill.bringToFront();
			togglePill.setText("⚾ FM");
		});
	}

	public boolean handleBackPressed() {
		if (!fmVisible) {
			return false;
		}
		if (webView.canGoBack()) {
			webView.goBack();
			return true;
		}
		showGame();
		return true;
	}

	private File findSaveStateFile(int slotNumber) {
		int zeroIdx = Math.max(0, slotNumber - 1);
		String suffix = "_" + zeroIdx + ".ppst";
		List<File> dirs = new ArrayList<>();
		try {
			File ext = Environment.getExternalStorageDirectory();
			if (ext != null) {
				dirs.add(new File(ext, "PSP/PPSSPP_STATE"));
				dirs.add(new File(ext, "Android/data/" + activity.getPackageName() + "/files/PSP/PPSSPP_STATE"));
			}
		} catch (Exception ignored) {}
		try {
			File appExt = activity.getExternalFilesDir(null);
			if (appExt != null) {
				dirs.add(new File(appExt, "PSP/PPSSPP_STATE"));
			}
		} catch (Exception ignored) {}

		for (File d : dirs) {
			if (!d.exists() || !d.isDirectory()) continue;
			File[] files = d.listFiles();
			if (files == null) continue;
			for (File f : files) {
				String name = f.getName();
				if (name.startsWith("NPJH50806") && name.endsWith(suffix)) {
					return f;
				}
			}
		}
		return null;
	}

	private class PowerProBridge {
		@JavascriptInterface
		public boolean isIntegratedApp() {
			return true;
		}

		@JavascriptInterface
		public void showGame() {
			FmWebViewOverlay.this.showGame();
		}

		@JavascriptInterface
		public void showFm() {
			FmWebViewOverlay.this.showFm();
		}

		@JavascriptInterface
		public void reloadFm() {
			mainHandler.post(() -> webView.loadUrl(FM_URL));
		}

		@JavascriptInterface
		public String loadSlot(int slotNumber) {
			File ppst = findSaveStateFile(slotNumber);
			if (ppst == null) {
				Log.w(TAG, "Save state not found for slot " + slotNumber);
				return "";
			}
			String quoted = "\"" + ppst.getAbsolutePath() + "\"";
			Log.i(TAG, "Auto-loading PPSSPP save state: " + quoted);
			NativeApp.sendMessageFromJava("shortcutParam", quoted);
			mainHandler.post(() -> Toast.makeText(
				activity,
				"⚾ " + slotNumber + "번 세이브 자동 로드 중...",
				Toast.LENGTH_SHORT
			).show());
			return ppst.getName();
		}
	}
}
