package com.topwise.premierpay.trans.receipt;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.os.RemoteException;
import android.text.TextUtils;

import com.google.zxing.BarcodeFormat;
import com.topwise.cloudpos.aidl.printer.AidlPrinter;
import com.topwise.cloudpos.aidl.printer.Align;
import com.topwise.cloudpos.aidl.printer.ImageUnit;
import com.topwise.cloudpos.aidl.printer.PrintItemObj;
import com.topwise.cloudpos.aidl.printer.PrintTemplate;
import com.topwise.cloudpos.aidl.printer.TextUnit;

import com.topwise.cloudpos.data.PrinterConstant;
import com.topwise.iamge.api.IImgProcessing;
import com.topwise.iamge.api.IImgProcessing.IPage.*;
import com.topwise.manager.utlis.DataUtils;

import com.topwise.premierpay.R;
import com.topwise.premierpay.app.TopApplication;
import com.topwise.premierpay.param.SysParam;
import com.topwise.premierpay.trans.model.Component;
import com.topwise.premierpay.trans.model.Device;
import com.topwise.premierpay.trans.model.ETransType;
import com.topwise.premierpay.trans.model.ResponseCode;
import com.topwise.premierpay.trans.model.TransData;
import com.topwise.premierpay.trans.model.TransResult;
import com.topwise.premierpay.utils.Utils;

import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * 创建日期：2021/4/2 on 14:09
 * 描述:
 * 作者:  wangweicheng
 */
public class ReceiptGeneratorTrans implements IReceiptGenerator {

    int receiptNo = 0;
    private TransData transData;
    private boolean isRePrint = false;
    private int receiptMax = 0;
    private String TAG = ReceiptGeneratorTrans.class.getSimpleName();

    /**
     *
     * @param transData
     * @param currentReceiptNo
     * @param receiptMax
     * @param isReprint
     */
    public ReceiptGeneratorTrans(TransData transData, int currentReceiptNo, int receiptMax, boolean isReprint) {
        this.transData = transData;
        this.receiptNo = currentReceiptNo;
        this.isRePrint = isReprint;
        this.receiptMax = receiptMax;
    }
    public void printRemote() {
        AidlPrinter printer = TopApplication.usdkManage.getPrinter();
        try {
            printer.addRuiImage(generateBinmap(), 0);
            printer.printRuiQueue(null);
        } catch (RemoteException e) {
            e.printStackTrace();
        }
    }


    @Override
    public Bitmap generateBinmap() {
        PrintTemplate template = PrintTemplate.getInstance();
        String temp = "", temp1 = "";
        Context context = TopApplication.mApp;
        Typeface typeface = Typeface.createFromAsset(context.getAssets(), "Topwise65.ttf");
        template.init(context, typeface);
        template.clear();

        ETransType eTransType = ETransType.valueOf(transData.getTransType());
        String divider = "--------------------------------";

        // Header
        android.graphics.Bitmap logo = android.graphics.BitmapFactory.decodeResource(context.getResources(), R.mipmap.premier_pay_logo);
        if (logo != null) {
            // Increased scaling to 420 as requested (Note: T6 standard is 384, but SDK may handle downscaling/centering)
            template.add(new ImageUnit(Align.CENTER, logo, 420, 180));
            template.add(new TextUnit("\n"));
        }

        if (isRePrint) {
            template.add(new TextUnit("*** DUPLICATE ***", LARGE, Align.CENTER).setBold(true));
            if ("VOID".equals(transData.getTransState())) {
                template.add(new TextUnit("--- TRANSACTION VOIDED ---", NORMAL, Align.CENTER));
            }
            template.add(new TextUnit("\n"));
        }

        template.add(new TextUnit(TopApplication.sysParam.get(SysParam.MERCH_NAME), LARGE, Align.CENTER).setBold(true));
        String address = TopApplication.sysParam.get(SysParam.LOCATION_INFO);
        if (!TextUtils.isEmpty(address)) {
            template.add(new TextUnit(address, NORMAL, Align.CENTER));
        }
        template.add(new TextUnit(divider, NORMAL, Align.CENTER));

        // Grid Layout
        String year = transData.getDatetime().substring(0, 4);
        String date = transData.getDate();
        String time = transData.getTime();
        String formattedDate = year + "/" + date.substring(0, 2) + "/" + date.substring(2, 4);
        String formattedTime = time.substring(0, 2) + ":" + time.substring(2, 4) + ":" + time.substring(4);

        template.add(1, new TextUnit("DATE", NORMAL, Align.LEFT), 1, new TextUnit(formattedDate, NORMAL, Align.RIGHT));
        template.add(1, new TextUnit("TIME", NORMAL, Align.LEFT), 1, new TextUnit(formattedTime, NORMAL, Align.RIGHT));
        template.add(1, new TextUnit("TID", NORMAL, Align.LEFT), 1, new TextUnit(TopApplication.sysParam.get(SysParam.TERMINAL_ID), NORMAL, Align.RIGHT));
        template.add(1, new TextUnit("STAN", NORMAL, Align.LEFT), 1, new TextUnit(String.format("%06d", transData.getTransNo()), NORMAL, Align.RIGHT));
        template.add(1, new TextUnit("RRN", NORMAL, Align.LEFT), 1, new TextUnit(transData.getRefNo(), NORMAL, Align.RIGHT));

        if (!TextUtils.isEmpty(transData.getReserved())) {
            template.add(1, new TextUnit("ERP REF", NORMAL, Align.LEFT), 1, new TextUnit(transData.getReserved(), NORMAL, Align.RIGHT));
        }
        template.add(new TextUnit(divider, NORMAL, Align.CENTER));

        // Card Info
        int enterMode = transData.getEnterMode();
        String modeStr = "";
        if (enterMode == Component.EnterMode.INSERT) modeStr = "CHIP";
        else if (enterMode == Component.EnterMode.CLSS_PBOC || enterMode == Component.EnterMode.QPBOC) modeStr = "CL";
        else if (enterMode == Component.EnterMode.SWIPE) modeStr = "SWIPE";
        else modeStr = "MANUAL";

        template.add(1, new TextUnit(transData.getEmvAppName() != null ? transData.getEmvAppName() : "CARD", NORMAL, Align.LEFT), 1, new TextUnit(modeStr, NORMAL, Align.RIGHT));
        template.add(new TextUnit(Utils.maskedCardNo(transData.getPan()), LARGE, Align.CENTER).setBold(true));
        template.add(new TextUnit(eTransType.getTransName().toUpperCase(), LARGE, Align.CENTER));
        template.add(new TextUnit("\n", NORMAL, Align.CENTER));

        // Totals
        temp = Utils.ftoYuan(transData.getAmount());
        template.add(new TextUnit("KES " + temp, LARGE, Align.CENTER).setBold(true));
        template.add(new TextUnit(divider, NORMAL, Align.CENTER));

        // Status
        String rspCode = transData.getResponseCode();
        if (transData.getTransresult() == TransResult.SUCC) {
            if (TextUtils.isEmpty(rspCode)) rspCode = "00";
            template.add(1, new TextUnit("RESP CODE", NORMAL, Align.LEFT), 1, new TextUnit(rspCode, NORMAL, Align.RIGHT));
            template.add(new TextUnit("APPROVED", LARGE, Align.CENTER).setBold(true));
        } else {
            if (TextUtils.isEmpty(rspCode)) rspCode = "FF";
            template.add(1, new TextUnit("RESP CODE", NORMAL, Align.LEFT), 1, new TextUnit(rspCode, NORMAL, Align.RIGHT));
            template.add(new TextUnit("DECLINED", LARGE, Align.CENTER).setBold(true));

            String reason = "";
            ResponseCode rc = TopApplication.rspCode.parse(rspCode);
            // Fix: Terminal screen uses TopApplication.rspCode.parse(rspCode) for host errors.
            // Matching POS screen exactly for decline text.
            if (rc != null && !TextUtils.isEmpty(rc.getMessage()) && !rc.getMessage().equalsIgnoreCase("Unknow")) {
                reason = rc.getMessage();
            } else {
                reason = TransResult.getMessage(context, transData.getTransresult());
            }

            template.add(new TextUnit(reason.toUpperCase(), NORMAL, Align.CENTER));
        }
        template.add(new TextUnit(divider, NORMAL, Align.CENTER));

        // EMV Block
        if (!TextUtils.isEmpty(transData.getAid())) {
            template.add(1, new TextUnit("AID", SMALL, Align.LEFT), 1, new TextUnit(transData.getAid(), SMALL, Align.RIGHT));
        }
        if (!TextUtils.isEmpty(transData.getTc())) {
            template.add(1, new TextUnit("TC", SMALL, Align.LEFT), 1, new TextUnit(transData.getTc(), SMALL, Align.RIGHT));
        }
        if (!TextUtils.isEmpty(transData.getTvr())) {
            template.add(1, new TextUnit("TVR", SMALL, Align.LEFT), 1, new TextUnit(transData.getTvr(), SMALL, Align.RIGHT));
        }
        if (!TextUtils.isEmpty(transData.getTsi())) {
            template.add(1, new TextUnit("TSI", SMALL, Align.LEFT), 1, new TextUnit(transData.getTsi(), SMALL, Align.RIGHT));
        }

        template.add(new TextUnit("\n", NORMAL, Align.CENTER));

        // Footer
        template.add(new TextUnit("v2.1.1_211", SMALL, Align.CENTER));

        String copyLabel = "";
        if (receiptMax == 3) {
            if (receiptNo == 0) copyLabel = "ACQUIRER COPY";
            else if (receiptNo == 1) copyLabel = "MERCHANT COPY";
            else copyLabel = "CUSTOMER COPY";
        } else {
            if (receiptNo == 0) copyLabel = "MERCHANT COPY";
            else copyLabel = "CUSTOMER COPY";
        }

        template.add(new TextUnit(copyLabel, LARGE, Align.CENTER).setBold(true));
        template.add(new TextUnit("\n\n\n\n"));

        return template.getPrintBitmap();
    }

    @Override
    public Bitmap generateBitmap() {
        IImgProcessing imgProcessing = TopApplication.topImage.getImgProcessing();
        IImgProcessing.IPage page = imgProcessing.createPage();
        String temp = "",temp1 = "";
        Context context = TopApplication.mApp;
        page.setTypeFace(TYPE_FACE);
        // 交易类型
        ETransType transType = ETransType.valueOf(transData.getTransType());
        SysParam sysParam = TopApplication.sysParam;

//        Bitmap imageLogoFile = Utils.getImageFromAssetsFile();
//        page.addLine().addUnit(imageLogoFile, EAlign.CENTER).addUnit(context.getString(R.string.pos_ticket),FONT_BIG, EAlign.CENTER);

        page.addLine().addUnit(context.getString(R.string.test_application), FONT_BIG);
        // 商户名称
        temp = TopApplication.sysParam.get(SysParam.MERCH_NAME);
        page.addLine().addUnit(context.getString(R.string.receipt_en_merchant_name),NORMAL, EAlign.LEFT);
        page.addLine().addUnit(temp,NORMAL, EAlign.LEFT);


        //商户编号
        page.addLine().addUnit(context.getString(R.string.receipt_en_merchant_code),NORMAL, EAlign.LEFT);
        page.addLine().addUnit(TopApplication.sysParam.get(SysParam.MERCH_ID),NORMAL, EAlign.LEFT);

        // 终端编号
        page.addLine().addUnit(context.getString(R.string.receipt_en_terminal_code_space),NORMAL, EAlign.LEFT);
        page.addLine().addUnit(TopApplication.sysParam.get(SysParam.TERMINAL_ID),NORMAL, EAlign.LEFT);
        //操作员
        page.addLine().addUnit(context.getString(R.string.receipt_en_oper_id_space) +"01",NORMAL, EAlign.LEFT);
        int enterMode = transData.getEnterMode();
        //发卡行 收单行
        temp = transData.getIsserCode();
        if (DataUtils.isNullString(temp)) temp = "";
        temp1 = transData.getAcqCode();
        if (DataUtils.isNullString(temp1)) temp1 = "";
        page.addLine().addUnit(context.getString(R.string.receipt_en_card_issue) + temp,NORMAL, EAlign.LEFT);
        page.addLine().addUnit(context.getString(R.string.receipt_en_card_acquire) + temp1,NORMAL, EAlign.LEFT);

        if (ETransType.TRANS_QR_SALE == transType || ETransType.TRANS_QR_VOID == transType ||
                ETransType.TRANS_QR_REFUND == transType ){

            temp = Utils.maskedCardNo(transData.getQrCode());
            page.addLine().addUnit(context.getString(R.string.scan_pay_code) ,NORMAL, EAlign.LEFT);
            page.addLine().addUnit(temp ,NORMAL, EAlign.LEFT);
        }else {
            //卡号
            temp = Utils.maskedCardNo(transData.getPan());
            if (enterMode == Component.EnterMode.MANAUL) {
                temp += " /M";
            } else if (enterMode == Component.EnterMode.SWIPE) {
                temp += " /S";
            } else if (enterMode == Component.EnterMode.INSERT) {
                temp += " /I";
            } else if (enterMode == Component.EnterMode.CLSS_PBOC || enterMode == Component.EnterMode.QPBOC) {
                temp += " /C";
            }
            page.addLine().addUnit(context.getString(R.string.receipt_en_card_no) ,NORMAL, EAlign.LEFT);
            page.addLine().addUnit(temp ,NORMAL, EAlign.LEFT);
        }



        //交易类型
        page.addLine().addUnit(context.getString(R.string.receipt_en_trans_type) ,NORMAL, EAlign.LEFT);
        page.addLine().addUnit(transType.getTransName().toUpperCase() ,LARGE, EAlign.CENTER);

        if (ETransType.TRANS_QR_SALE == transType || ETransType.TRANS_QR_VOID == transType ||
                ETransType.TRANS_QR_REFUND == transType ){
            if (transType == ETransType.TRANS_QR_VOID || transType == ETransType.TRANS_QR_REFUND){
                page.addLine().addUnit(context.getString(R.string.orig_pay_voucher_num), FONT_NORMAL);
                page.addLine().addUnit(imgProcessing.generateBarCode(
                        transData.getOrigQrVoucher(), 400, 100, BarcodeFormat.CODE_128), EAlign.CENTER);
                page.addLine().addUnit(transData.getOrigQrVoucher(), FONT_NORMAL, EAlign.CENTER);
            }else {
                page.addLine().addUnit(context.getString(R.string.pay_voucher_num), FONT_NORMAL);
                page.addLine().addUnit(imgProcessing
                        .generateBarCode(transData.getQrVoucher(), 400, 100, BarcodeFormat.CODE_128), EAlign.CENTER);
                page.addLine().addUnit(transData.getQrVoucher(), FONT_NORMAL, EAlign.CENTER);
            }
        }else {

            //有效期
            temp = transData.getExpDate();
            if (!DataUtils.isNullString(temp)){
                temp = temp.substring(0,2) + "/" + temp.substring(2);
            }else {
                temp = "";
            }
            page.addLine().addUnit(context.getString(R.string.receipt_en_card_date) +" " +temp,NORMAL, EAlign.LEFT);

            //流水
            temp = String.format("%06d",transData.getTransNo());
            temp1 = String.format("%06d",transData.getBatchNo());
            page.addLine().addUnit(context.getString(R.string.receipt_en_trans_no) +temp,NORMAL, EAlign.LEFT);
            // 批次
            page.addLine().addUnit(context.getString(R.string.receipt_en_batch_num_colon)  +temp1,NORMAL, EAlign.LEFT);

            //授权码
            temp = transData.getAuthCode();
            if (DataUtils.isNullString(temp)) temp= "";
            page.addLine().addUnit(context.getString(R.string.receipt_en_auth_code) +temp,NORMAL, EAlign.LEFT);

            //系统参考号
            temp = transData.getRefNo();
            if (DataUtils.isNullString(temp)) temp= "";
            page.addLine().addUnit(context.getString(R.string.receipt_en_ref_no) +temp,NORMAL, EAlign.LEFT);

            if (!TextUtils.isEmpty(transData.getReserved())) {
                page.addLine().addUnit("ERP REF:" + transData.getReserved(), NORMAL, EAlign.LEFT);
            }
        }

        temp = Utils.getTransDataTime(transData);
        //时间日期
        page.addLine().addUnit(context.getString(R.string.receipt_en_date) ,NORMAL, EAlign.LEFT);
        page.addLine().addUnit(temp,NORMAL, EAlign.LEFT);



        temp = Utils.ftoYuan(transData.getAmount());
        //金额
        page.addLine().addUnit(context.getString(R.string.receipt_en_amount_sale) ,NORMAL, EAlign.LEFT);
        if (transType == ETransType.TRANS_QR_VOID ||transType == ETransType.TRANS_QR_REFUND
                ||transType == ETransType.TRANS_VOID  ||transType == ETransType.TRANS_REFUND ){
            page.addLine().addUnit("KES: -"+temp ,NORMAL, EAlign.CENTER);
        }else {
            page.addLine().addUnit("KES: "+temp ,NORMAL, EAlign.CENTER);
        }

        if (transData.getTransresult() != TransResult.SUCC) {
            String rspCode = transData.getResponseCode();
            if (TextUtils.isEmpty(rspCode)) rspCode = "FF";

            String reason = "";
            ResponseCode rc = TopApplication.rspCode.parse(rspCode);
            if (rc != null && !TextUtils.isEmpty(rc.getMessage()) && !rc.getMessage().equalsIgnoreCase("Unknow")) {
                reason = rc.getMessage();
            } else {
                reason = TransResult.getMessage(context, transData.getTransresult());
            }

            page.addLine().addUnit("RESP CODE: " + rspCode, NORMAL, EAlign.LEFT);
            page.addLine().addUnit("Reason: " + reason.toUpperCase(), NORMAL, EAlign.CENTER);
        }

        //AID	    M	Tag 84
        //App Name	M	Tag 9F12
        //TC	    M	Tag 9F26 (2GAC)
        //TVR	    M	Tag 95 (2GAC)
        //TSI	    M	Tag 9B (2GAC)
        //Card Holder Name	M	Tag 5F20
        //AID  Appname
        temp = transData.getAid();
        if (!TextUtils.isEmpty(temp))
            page.addLine().addUnit("AID:" + temp,SMALL, EAlign.LEFT);

        temp = transData.getEmvAppName();
        if (!TextUtils.isEmpty(temp))
            page.addLine().addUnit("APPNAME:" + temp,SMALL, EAlign.LEFT);

        temp = transData.getTc();
        if (!TextUtils.isEmpty(temp))
            page.addLine().addUnit("TC:" + temp,SMALL, EAlign.LEFT);

        temp = transData.getTvr();
        temp1 = transData.getTsi();
        if (!TextUtils.isEmpty(temp) && !TextUtils.isEmpty(temp1))
            page.addLine().addUnit("TVR:" + temp + "  TSI:" + temp1,SMALL, EAlign.LEFT);

        //TVR  TSI

        temp = transData.getCardHolderName();
        if (!TextUtils.isEmpty(temp))
            page.addLine().addUnit(temp,SMALL, EAlign.LEFT);

        //
        temp = transData.getElecSignature();
        if ((!TextUtils.isEmpty(temp) ) && ("Y".equals(TopApplication.sysParam.get(SysParam.PARAM_ELEC_SIGN))) ){
            FileInputStream fis = null;
            try {
                 fis = new FileInputStream(Utils.getEsignPath(context)+temp);
                int length = fis.available();
                byte [] buffer = new byte[length];
                fis.read(buffer);
                Bitmap bitmap = TopApplication.topImage.getImgProcessing().jbigToBitmap(buffer);
                page.addLine().addUnit(bitmap,EAlign.CENTER);
            } catch (FileNotFoundException e) {
                e.printStackTrace();
            } catch (IOException e) {
                e.printStackTrace();
            }finally {
                if(fis!= null){
                    try {
                        fis.close();
                    } catch (IOException e) {
                        e.printStackTrace();
                    }
                }
            }
        }



        if (isRePrint){
            //template.add(new TextUnit("\n"));
            page.addLine().addUnit(context.getString(R.string.receipt_print_agian),NORMAL, EAlign.LEFT);
            if ("VOID".equals(transData.getTransState())){
                page.addLine().addUnit(context.getString(R.string.receipt_had_void),NORMAL, EAlign.LEFT);
            }
        }
        page.addLine().addUnit(context.getString(R.string.receipt_en_verify),SMALL, EAlign.CENTER);

        //
        if (receiptMax == 3){
            if (receiptNo == 0) {
                page.addLine().addUnit(context.getString(R.string.receipt_stub_acquire),SMALL, EAlign.CENTER);
            } else if (receiptNo == 1) {
                page.addLine().addUnit(context.getString(R.string.receipt_stub_merchant),SMALL, EAlign.CENTER);
            } else {
                page.addLine().addUnit(context.getString(R.string.receipt_stub_user),SMALL, EAlign.CENTER);
            }
        }else { //1 - 2
            if (receiptNo == 0){
                page.addLine().addUnit(context.getString(R.string.receipt_stub_merchant),SMALL, EAlign.CENTER);
            }else {
                page.addLine().addUnit(context.getString(R.string.receipt_stub_user),SMALL, EAlign.CENTER);
            }
        }
        page.addLine().addUnit(getTerminalandAppVersion(),SMALL, EAlign.CENTER);

        page.addLine().addUnit("\n\n\n\n", FONT_NORMAL);
        return imgProcessing.pageToBitmap(page, 384);
    }

    @Override
    public String generateStr() {
        return null;
    }

    private String getTerminalandAppVersion(){
        return Device.gerModel() +" " + TopApplication.version;
    }
}
