package com.lan.filetransfer;

import android.graphics.Color;
import android.view.*;
import android.widget.TextView;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;
import com.lan.filetransfer.core.discovery.DeviceRecord;
import com.lan.filetransfer.core.discovery.ModelNameResolver;
import java.util.*;

/** Stable-ID nearby device list with diff-based updates. */
public final class NearbyDeviceAdapter extends RecyclerView.Adapter<NearbyDeviceAdapter.Holder> {
    public interface OnClick {void onClick(DeviceRecord device);}
    private final OnClick onClick;private List<DeviceRecord> rows=Collections.emptyList();
    public NearbyDeviceAdapter(OnClick onClick){this.onClick=onClick;setHasStableIds(true);}
    public void submit(List<DeviceRecord> next){List<DeviceRecord> safe=new ArrayList<>(next);List<DeviceRecord> old=rows;DiffUtil.DiffResult diff=DiffUtil.calculateDiff(new DiffUtil.Callback(){public int getOldListSize(){return old.size();}public int getNewListSize(){return safe.size();}public boolean areItemsTheSame(int a,int b){return old.get(a).key().equals(safe.get(b).key())||old.get(a).ip.equals(safe.get(b).ip);}public boolean areContentsTheSame(int a,int b){DeviceRecord x=old.get(a),y=safe.get(b);return x.udid.equals(y.udid)&&x.ip.equals(y.ip)&&x.tcpPort==y.tcpPort&&x.deviceName.equals(y.deviceName)&&x.lastSeenMs==y.lastSeenMs&&x.firstCap==y.firstCap&&x.isMock==y.isMock&&x.modelInfo.displayTitle.equals(y.modelInfo.displayTitle);}});rows=Collections.unmodifiableList(safe);diff.dispatchUpdatesTo(this);}
    public DeviceRecord get(int position){return rows.get(position);}
    @Override public long getItemId(int position){String key=rows.get(position).key();return ((long)key.hashCode()<<32)^(key.length()&0xffffffffL);}
    @Override public int getItemCount(){return rows.size();}
    @Override public Holder onCreateViewHolder(ViewGroup parent,int type){return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_nearby_device,parent,false));}
    @Override public void onBindViewHolder(Holder h,int position){DeviceRecord d=rows.get(position);ModelNameResolver.Category c=d.modelInfo.category;h.type.setText(c==ModelNameResolver.Category.PHONE?"\u624b\u673a":c==ModelNameResolver.Category.TABLET?"\u5e73\u677f":c==ModelNameResolver.Category.COMPUTER?"\u7535\u8111":"\u5176\u4ed6");h.title.setText(d.modelInfo.displayTitle);h.subtitle.setText(d.modelInfo.subtitle);h.mock.setVisibility(d.isMock?View.VISIBLE:View.GONE);h.address.setText(d.ip+"  |  TCP "+d.tcpPort+"  |  ID …"+d.udid.substring(Math.max(0,d.udid.length()-6)));long age=Math.max(0,(System.currentTimeMillis()-d.lastSeenMs)/1000);h.online.setText(age<=5?"\u5728\u7ebf":""+age+"s \u524d\u6d3b\u8dc3");h.online.setTextColor(Color.parseColor(age<=5?"#169778":"#7D8D86"));h.itemView.setOnClickListener(v->onClick.onClick(d));}
    static final class Holder extends RecyclerView.ViewHolder{final TextView type,title,subtitle,mock,address,online;Holder(View v){super(v);type=v.findViewById(R.id.nearby_type);title=v.findViewById(R.id.nearby_title);subtitle=v.findViewById(R.id.nearby_subtitle);mock=v.findViewById(R.id.nearby_mock);address=v.findViewById(R.id.nearby_address);online=v.findViewById(R.id.nearby_online);}}
}
