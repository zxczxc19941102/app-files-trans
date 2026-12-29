from pathlib import Path
files={
'app/src/main/res/values/strings.xml':'''<resources><string name="app_name">文件传输助手</string></resources>''',
'app/src/main/res/values/styles.xml':'''<resources>
<style name="AppTheme" parent="android:style/Theme.Material.Light.NoActionBar">
<item name="android:fontFamily">sans</item><item name="android:colorAccent">#00C985</item>
<item name="android:statusBarColor">#169778</item><item name="android:navigationBarColor">#FFFFFF</item>
<item name="android:windowLightStatusBar">false</item><item name="android:windowLightNavigationBar">true</item>
<item name="android:windowActionModeOverlay">true</item><item name="android:windowBackground">#FFFFFF</item>
</style></resources>''',
'app/src/main/res/drawable/qr_card.xml':'''<shape xmlns:android="http://schemas.android.com/apk/res/android"><solid android:color="#FFFFFF"/><corners android:radius="12dp"/><padding android:left="6dp" android:top="6dp" android:right="6dp" android:bottom="6dp"/></shape>''',
'app/src/main/res/drawable/menu_background.xml':'''<shape xmlns:android="http://schemas.android.com/apk/res/android"><solid android:color="#FFFFFF"/><corners android:radius="8dp"/><stroke android:width="1dp" android:color="#E6EEEB"/></shape>''',
'app/src/main/res/drawable/ic_notification.xml':'''<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24"><path android:fillColor="#FFFFFFFF" android:pathData="M3,3h18v13H3zM1,18h22v3H1z"/><path android:fillColor="#00000000" android:strokeColor="#FF169778" android:strokeWidth="2" android:pathData="M8,10h8M12,6l4,4 -4,4"/></vector>''',
'app/src/main/res/drawable/ic_app.xml':'''<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="48dp" android:height="48dp" android:viewportWidth="48" android:viewportHeight="48"><path android:fillColor="#169778" android:pathData="M0,0h48v48H0z"/><path android:fillColor="#FFFFFF" android:pathData="M10,12h28v19H10zM7,34h34v4H7z"/><path android:fillColor="#169778" android:pathData="M16,21h11l-3,-3 2,-2 7,7 -7,7 -2,-2 3,-4H16z"/></vector>''',
'app/src/main/res/drawable/empty_files.xml':'''<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="180dp" android:height="130dp" android:viewportWidth="240" android:viewportHeight="170">
<path android:fillColor="#F0F8F7" android:pathData="M27,68C20,33 64,35 86,29C106,1 169,7 178,41C225,47 228,122 185,139H50C13,135 7,92 27,68z"/>
<path android:fillColor="#E2EEE7" android:pathData="M22,145C22,132 217,130 217,145C217,165 22,167 22,145z"/>
<path android:fillColor="#76CBB6" android:pathData="M50,53h50l12,12h77v77H50z"/>
<path android:fillColor="#FFFFFF" android:pathData="M72,42h78v71H72z"/>
<path android:fillColor="#D5ECE5" android:pathData="M83,57h54v5H83zM83,71h46v5H83zM83,85h40v5H83z"/>
<path android:fillColor="#30AA90" android:pathData="M45,84h151l-16,64H58z"/>
<path android:fillColor="#A6DDC8" android:pathData="M100,108h39v6h-39zM107,120h25v4h-25z"/>
<path android:strokeColor="#6EBAA8" android:strokeWidth="3" android:fillColor="#00000000" android:pathData="M32,112L19,96M29,125L12,120M206,87l14,-11M204,106l22,-3M171,24l8,-4 8,4"/>
</vector>''',
'app/src/main/res/layout/activity_main.xml':'''<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android" android:id="@+id/root" android:layout_width="match_parent" android:layout_height="match_parent" android:orientation="vertical" android:background="#FFFFFF">
<LinearLayout android:id="@+id/transfer_page" android:layout_width="match_parent" android:layout_height="0dp" android:layout_weight="1" android:orientation="vertical">
<ScrollView android:layout_width="match_parent" android:layout_height="0dp" android:layout_weight="1.08" android:fillViewport="true" android:background="#169778">
<LinearLayout android:layout_width="match_parent" android:layout_height="wrap_content" android:orientation="vertical" android:gravity="center_horizontal" android:paddingBottom="12dp">
<RelativeLayout android:layout_width="match_parent" android:layout_height="50dp">
<TextView android:layout_width="60dp" android:layout_height="match_parent" android:text="120" android:textStyle="bold" android:textSize="29sp" android:textColor="#A5EC33" android:gravity="center" />
<TextView android:layout_width="wrap_content" android:layout_height="match_parent" android:layout_centerHorizontal="true" android:text="传文件到电脑" android:textSize="20sp" android:textColor="#FFFFFF" android:gravity="center" />
<Button android:id="@+id/menu" android:layout_width="48dp" android:layout_height="48dp" android:layout_alignParentEnd="true" android:text="⋮" android:textSize="30sp" android:textColor="#FFFFFF" android:background="?android:attr/selectableItemBackgroundBorderless" android:contentDescription="更多菜单" />
</RelativeLayout>
<LinearLayout android:layout_width="232dp" android:layout_height="wrap_content" android:orientation="vertical" android:gravity="center" android:background="@drawable/qr_card" android:layout_marginTop="4dp">
<ImageView android:id="@+id/qr" android:layout_width="174dp" android:layout_height="174dp" android:contentDescription="当前局域网访问地址二维码" android:scaleType="fitCenter" />
<TextView android:id="@+id/address" android:layout_width="match_parent" android:layout_height="38dp" android:gravity="center" android:singleLine="true" android:ellipsize="middle" android:text="启动后显示访问地址  ▣" android:textSize="12sp" android:textColor="#253E37" android:background="?android:attr/selectableItemBackground" android:contentDescription="点击复制完整访问地址" />
</LinearLayout>
<LinearLayout android:layout_width="match_parent" android:layout_height="38dp" android:gravity="center" android:orientation="horizontal">
<TextView android:id="@+id/status" android:layout_width="wrap_content" android:layout_height="wrap_content" android:text="服务已停止" android:textColor="#FFFFFF" android:textSize="12sp" android:layout_marginEnd="8dp" />
<Button android:id="@+id/start_stop" android:layout_width="wrap_content" android:layout_height="36dp" android:minHeight="0dp" android:minWidth="80dp" android:text="启动服务" android:textSize="12sp" android:textColor="#FFFFFF" android:backgroundTint="#137B64" />
</LinearLayout>
<TextView android:layout_width="match_parent" android:layout_height="wrap_content" android:layout_marginHorizontal="20dp" android:text="方式1：打开电脑浏览器，输入以上的地址即可互传" android:textSize="12sp" android:textColor="#E2F5EF" android:lineSpacingExtra="3dp" />
<TextView android:layout_width="match_parent" android:layout_height="wrap_content" android:layout_marginHorizontal="20dp" android:layout_marginTop="5dp" android:text="方式2：打开手机浏览器，扫描以上二维码即可互传" android:textSize="12sp" android:textColor="#E2F5EF" />
</LinearLayout></ScrollView>
<LinearLayout android:layout_width="match_parent" android:layout_height="0dp" android:layout_weight="1" android:orientation="vertical" android:background="#FAFCFB">
<LinearLayout android:layout_width="match_parent" android:layout_height="50dp" android:gravity="center_vertical" android:paddingHorizontal="12dp" android:background="#FFFFFF">
<View android:layout_width="3dp" android:layout_height="19dp" android:background="#27AD87" />
<TextView android:layout_width="0dp" android:layout_height="wrap_content" android:layout_weight="1" android:layout_marginStart="7dp" android:text="选择要共享的文件列表" android:textSize="15sp" android:textColor="#263A34" android:textStyle="bold" />
<Button android:id="@+id/search_toggle" android:layout_width="36dp" android:layout_height="44dp" android:minWidth="0dp" android:padding="0dp" android:text="⌕" android:textSize="25sp" android:contentDescription="搜索与排序" android:background="?android:attr/selectableItemBackgroundBorderless" />
<Button android:id="@+id/add" android:layout_width="40dp" android:layout_height="44dp" android:padding="0dp" android:minWidth="0dp" android:text="⊕" android:textSize="30sp" android:textColor="#27AD87" android:contentDescription="添加共享文件" android:background="?android:attr/selectableItemBackgroundBorderless" />
</LinearLayout>
<LinearLayout android:id="@+id/search_bar" android:layout_width="match_parent" android:layout_height="44dp" android:orientation="horizontal" android:visibility="gone" android:gravity="center_vertical" android:paddingHorizontal="10dp">
<EditText android:id="@+id/search" android:layout_width="0dp" android:layout_height="match_parent" android:layout_weight="1" android:singleLine="true" android:inputType="text" android:hint="搜索当前共享列表" android:textSize="14sp" android:importantForAutofill="no" />
<Button android:id="@+id/sort" android:layout_width="80dp" android:layout_height="match_parent" android:text="排序 ↓" android:textSize="12sp" android:background="?android:attr/selectableItemBackgroundBorderless" />
</LinearLayout>
<FrameLayout android:layout_width="match_parent" android:layout_height="0dp" android:layout_weight="1">
<androidx.recyclerview.widget.RecyclerView android:id="@+id/files" android:layout_width="match_parent" android:layout_height="match_parent" android:clipToPadding="false" android:paddingBottom="8dp" />
<LinearLayout android:id="@+id/empty" android:layout_width="match_parent" android:layout_height="match_parent" android:orientation="vertical" android:gravity="center">
<ImageView android:layout_width="150dp" android:layout_height="110dp" android:src="@drawable/empty_files" android:importantForAccessibility="no" />
<TextView android:id="@+id/empty_text" android:layout_width="wrap_content" android:layout_height="wrap_content" android:layout_marginTop="8dp" android:text="共享文件为空，请先导入" android:textColor="#8C9C96" android:textSize="15sp" />
</LinearLayout>
</FrameLayout>
<TextView android:id="@+id/storage" android:layout_width="match_parent" android:layout_height="wrap_content" android:paddingHorizontal="12dp" android:paddingVertical="5dp" android:textColor="#7D8D86" android:textSize="10sp" android:maxLines="2" android:ellipsize="middle" />
</LinearLayout></LinearLayout>
<ScrollView android:id="@+id/about_page" android:layout_width="match_parent" android:layout_height="0dp" android:layout_weight="1" android:visibility="gone" android:fillViewport="true">
<TextView android:id="@+id/about_text" android:layout_width="match_parent" android:layout_height="wrap_content" android:padding="28dp" android:textColor="#283F36" android:textSize="17sp" android:lineSpacingExtra="10dp" />
</ScrollView>
<View android:layout_width="match_parent" android:layout_height="1dp" android:background="#E6EEE9" />
<LinearLayout android:layout_width="match_parent" android:layout_height="62dp" android:orientation="horizontal" android:background="#FFFFFF">
<TextView android:id="@+id/nav_transfer" android:layout_width="0dp" android:layout_height="match_parent" android:layout_weight="1" android:gravity="center" android:text="▱\n传电脑" android:textColor="#169778" android:textSize="15sp" android:background="?android:attr/selectableItemBackground" />
<TextView android:id="@+id/nav_about" android:layout_width="0dp" android:layout_height="match_parent" android:layout_weight="1" android:gravity="center" android:text="ⓘ\n关于我们" android:textColor="#7E8883" android:textSize="15sp" android:background="?android:attr/selectableItemBackground" />
</LinearLayout></LinearLayout>''',
'app/src/main/res/layout/item_file.xml':'''<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android" android:layout_width="match_parent" android:layout_height="70dp" android:orientation="horizontal" android:gravity="center_vertical" android:paddingHorizontal="12dp" android:background="?android:attr/selectableItemBackground">
<TextView android:layout_width="36dp" android:layout_height="42dp" android:gravity="center" android:text="▤" android:textSize="28sp" android:textColor="#37A98A" />
<LinearLayout android:layout_width="0dp" android:layout_height="wrap_content" android:layout_weight="1" android:orientation="vertical" android:paddingStart="8dp">
<TextView android:id="@+id/file_name" android:layout_width="match_parent" android:layout_height="wrap_content" android:singleLine="true" android:ellipsize="middle" android:textSize="15sp" android:textColor="#283F36" />
<TextView android:id="@+id/file_meta" android:layout_width="match_parent" android:layout_height="wrap_content" android:maxLines="2" android:ellipsize="end" android:textSize="11sp" android:textColor="#84958D" android:layout_marginTop="4dp" />
</LinearLayout>
<Button android:id="@+id/file_actions" android:layout_width="44dp" android:layout_height="48dp" android:text="⋮" android:textSize="24sp" android:contentDescription="文件操作" android:background="?android:attr/selectableItemBackgroundBorderless" />
</LinearLayout>'''
}
for name,text in files.items():
 p=Path(name);p.parent.mkdir(parents=True,exist_ok=True);p.write_text(text,encoding='utf-8')
print('Created Android resources')
