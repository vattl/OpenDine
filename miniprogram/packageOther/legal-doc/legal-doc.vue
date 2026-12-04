<template>
  <view class="legal-page">
    <view class="legal-tabs">
      <view
        class="legal-tab"
        :class="{ 'legal-tab--active': docType === 'service' }"
        @tap="switchTab('service')"
      >
        用户服务协议
      </view>
      <view
        class="legal-tab"
        :class="{ 'legal-tab--active': docType === 'privacy' }"
        @tap="switchTab('privacy')"
      >
        隐私保护指引
      </view>
    </view>

    <scroll-view class="legal-scroll" scroll-y>
      <view class="legal-card" v-if="docType === 'service'">
        <text class="doc-title">老肥家烧烤小程序用户服务协议</text>
        <text class="doc-meta">更新日期：2026年12月03日 · 生效日期：2026年12月03日</text>

        <text class="doc-lead">
          欢迎您使用「老肥家烧烤」微信小程序（以下简称“本小程序”）。请您在点击同意或使用本小程序提供的点餐、会员、储值、优惠券及外卖/自提等相关服务前，仔细阅读并充分理解本协议全部条款。若您不同意本协议的任何内容，可停止使用相关服务。
        </text>

        <view class="doc-sec">
          <text class="sec-h">一、协议适用范围与服务主体</text>
          <text class="sec-p">1.1 本协议由您与「老肥家烧烤」小程序运营方（以下简称“我们”或“商家”）共同缔结，对双方具有同等法律约束力。</text>
          <text class="sec-p">1.2 本小程序为您提供门店扫码堂食点餐、同桌协同点餐、打包自提、外卖配送、在线支付、会员积分、储值余额、优惠券领取与核销、排队取号、订单查询及售后咨询等服务。</text>
        </view>

        <view class="doc-sec">
          <text class="sec-h">二、账号登录与手机号授权说明</text>
          <text class="sec-p">2.1 您可通过微信一键登录使用本小程序。您知悉并同意，仅在您主动阅读并勾选同意相关协议后，我们才会发起登录或信息授权请求。</text>
          <text class="sec-p">2.2 手机号授权属于可选项：授权绑定手机号后，您可享受堂食「先吃后付」、会员资产同步（积分/储值余额/优惠券）、订单状态及出餐通知服务；如您选择暂不绑定手机号，仍可使用点餐服务，但堂食订单需采用「先付款、后出餐」方式完成支付后由后厨安排制作。</text>
          <text class="sec-p">2.3 您应妥善保管自身微信账号及设备安全，通过您的登录态在本小程序内完成的点餐、加菜、支付与储值操作均视为您本人意愿。</text>
        </view>

        <view class="doc-sec">
          <text class="sec-h">三、点餐、同桌协同、支付与退款规则</text>
          <text class="sec-p">3.1 堂食点餐：扫描门店对应桌台二维码即可进入点餐或查看本桌当前未结账订单。同桌顾客扫描同一桌台码可实时同步共享购物车；任意成员提交订单后，后厨将按订单状态与支付规则制作出餐。</text>
          <text class="sec-p">3.2 打包自提与外卖配送：打包与外卖订单需在提交后完成在线支付，支付成功后门店接单制作。外卖配送范围、起送价、配送费及预计送达时间以确认订单页实时展示为准。</text>
          <text class="sec-p">3.3 价格与优惠：菜品价格、规格加价、打包费、服务费（如有）及优惠券/会员折扣以提交订单页面展示为准。优惠券使用条件、有效期、适用场景及叠加限制以券面规则为准。</text>
          <text class="sec-p">3.4 会员储值：您通过会员充值页面充值的本金与活动赠送金额仅限在适用门店消费抵扣，具体充送档位以充值页实时公示为准。如需退费或对账务有异议，请联系门店收银台核实处理。</text>
          <text class="sec-p">3.5 取消与退款：未接单或尚未开始制作的订单可申请取消；已开始制作或已出餐的餐饮商品因生鲜现制属性，如无质量问题原则上不支持无理由退款。因菜品售罄、配送异常或商家原因无法履约的，我们将为您原路退还对应款项。</text>
        </view>

        <view class="doc-sec">
          <text class="sec-h">四、用户行为规范</text>
          <text class="sec-p">4.1 您承诺不利用本小程序实施恶意刷单、逃单、虚假下单、恶意占台、篡改接口数据、利用系统漏洞套取优惠券或储值赠送等违法违规行为。</text>
          <text class="sec-p">4.2 若发生上述违规或恶意逃单行为，我们有权采取限制先吃后付资格、冻结异常优惠权益、暂停服务及依法追究责任等措施。</text>
        </view>

        <view class="doc-sec">
          <text class="sec-h">五、知识产权与服务变更</text>
          <text class="sec-p">5.1 本小程序内的品牌标识、菜品图文、界面设计及软件程序均受相关法律法规保护，未经书面许可不得擅自复制、抓取或用于商业用途。</text>
          <text class="sec-p">5.2 因网络故障、第三方支付通道维护、不可抗力或门店临时调整营业时间导致服务中断或菜品售罄的，我们将及时在小程序公告并协助处理，不承担超出法律规定范围的间接损失。</text>
        </view>

        <view class="doc-sec">
          <text class="sec-h">六、协议更新与争议解决</text>
          <text class="sec-p">6.1 我们可根据业务调整或法律法规变化修订本协议并在本页面更新公示。修订内容生效后，您继续使用本小程序即视为接受修订后的协议。</text>
          <text class="sec-p">6.2 本协议适用中华人民共和国法律。如发生争议，双方应首先友好协商解决；协商不成的，任一方均可向门店运营方所在地有管辖权的人民法院提起诉讼。</text>
          <text class="sec-p">6.3 客服与门店联系方式：您可在小程序内查看门店联系电话或直接联系门店前台工作人员。</text>
        </view>
      </view>

      <view class="legal-card" v-else>
        <text class="doc-title">老肥家烧烤小程序隐私保护指引</text>
        <text class="doc-meta">更新日期：2026年12月03日 · 生效日期：2026年12月03日</text>

        <text class="doc-lead">
          「老肥家烧烤」高度重视您的个人信息与隐私保护。本指引依据《中华人民共和国个人信息保护法》《网络安全法》及《微信小程序平台运营规范》制定，向您清晰说明我们如何收集、使用、存储和保护您的个人信息，以及您享有的权利。
        </text>

        <view class="doc-sec">
          <text class="sec-h">一、我们收集和使用的个人信息清单</text>
          <text class="sec-p">我们严格遵循合法、正当、必要和诚信原则，仅在您主动触发对应业务功能并明示同意时收集以下信息：</text>
          <text class="sec-p">1. 微信登录凭证与账号标识（OpenID）：在您点击「微信一键登录」后收集，用于识别您的用户身份、关联订单记录、同步同桌点餐状态及保障交易安全。</text>
          <text class="sec-p">2. 手机号码：仅在您主动点击「微信手机号一键授权」后通过微信官方加密接口获取，用于会员身份核验、开通堂食先吃后付资格、同步积分/余额/优惠券资产以及订单异常时联系您。拒绝提供手机号不会阻止您正常浏览菜单或通过先付后吃方式下单。</text>
          <text class="sec-p">3. 昵称、头像与生日（选填）：仅在您主动编辑个人资料时收集，用于页面展示及会员生日权益发放。</text>
          <text class="sec-p">4. 位置信息（选填）：仅在您主动授权后用于计算您与门店的距离、推荐就近门店及外卖配送地址选点与配送范围校验；我们不会在后台持续追踪您的轨迹。</text>
          <text class="sec-p">5. 收货地址与联系人信息（仅外卖场景）：在您使用外卖配送服务时收集收货人姓名、联系电话及详细地址，用于骑手配送与售后联系。</text>
          <text class="sec-p">6. 订单与交易记录：包含您提交的菜品明细、桌号、支付方式、支付状态、积分变动、储值余额及优惠券使用记录，用于履约出餐、财务对账、售后服务及依法留存交易凭证。</text>
          <text class="sec-p">7. 相机/扫码权限（仅扫码场景）：在您点击「扫码点餐」时调用微信扫一扫识别桌台二维码，不会保存您的相机画面。</text>
        </view>

        <view class="doc-sec">
          <text class="sec-h">二、权限申请与拒绝说明</text>
          <text class="sec-p">2.1 我们不会在您未主动操作时默认勾选隐私协议或强制索取非必要权限。</text>
          <text class="sec-p">2.2 您可随时在微信客户端「右上角更多 → 设置 → 隐私设置 / 授权管理」中查看或撤回位置、订阅消息等授权；撤回授权不影响此前基于您的同意已完成的交易处理。</text>
        </view>

        <view class="doc-sec">
          <text class="sec-h">三、信息存储地点、期限与安全保护</text>
          <text class="sec-p">3.1 存储地点：我们在中华人民共和国境内收集和产生的个人信息将存储于中国境内服务器，不涉及跨境传输。</text>
          <text class="sec-p">3.2 存储期限：我们仅在实现业务目的及法律法规要求的最短期限内保留您的个人信息（例如电子商务及税务相关交易记录依法留存不少于三年），超期后将进行删除或匿名化处理。</text>
          <text class="sec-p">3.3 安全措施：我们采用 HTTPS/WSS 加密传输、访问权限隔离、敏感凭据加密存储及日志脱敏等技术与管理措施，防范数据泄露、篡改或未经授权访问。</text>
        </view>

        <view class="doc-sec">
          <text class="sec-h">四、信息共享、转让与公开披露</text>
          <text class="sec-p">4.1 我们不会向任何无关第三方出售、出租或非法提供您的个人信息。</text>
          <text class="sec-p">4.2 为完成支付、外卖配送或消息通知，我们仅在最小必要范围内与合规第三方服务商交互：例如向微信支付（财付通）传递订单号与金额完成收付款，或在外卖场景向履约配送方提供收货地址与联系电话。</text>
          <text class="sec-p">4.3 除法律法规强制要求或行政司法机关依法调取外，我们不会公开披露您的个人信息。</text>
        </view>

        <view class="doc-sec">
          <text class="sec-h">五、您的个人信息权利</text>
          <text class="sec-p">5.1 查询与更正：您可随时在「我的」及「个人资料」页面查询或修改您的昵称、头像、收货地址、订单与会员资产记录。</text>
          <text class="sec-p">5.2 删除与注销：如您需要删除特定个人信息、解除手机号绑定或注销会员账号，可联系门店客服或前台工作人员核验身份后处理，我们将在 15 个工作日内完成核查与响应。</text>
        </view>

        <view class="doc-sec">
          <text class="sec-h">六、未成年人保护</text>
          <text class="sec-p">6.1 本小程序主要面向成年消费者提供餐饮点餐服务。若您为未满 14 周岁的未成年人，请在监护人陪同并同意的情况下使用本小程序及相关支付功能。</text>
        </view>

        <view class="doc-sec">
          <text class="sec-h">七、本指引的更新与联系我们</text>
          <text class="sec-p">7.1 如因业务变化或法律法规更新需要修订本指引，我们将及时在本页面公示更新版本；涉及核心收集目的或方式重大变更的，将重新征得您的明示同意。</text>
          <text class="sec-p">7.2 若您对本隐私保护指引有任何疑问、意见或投诉，可通过小程序内公示的门店联系电话与我们联系。</text>
        </view>
      </view>
      <view class="legal-bottom-spacer"></view>
    </scroll-view>
  </view>
</template>

<script>
export default {
  data() {
    return {
      docType: "service",
    };
  },
  onLoad(options) {
    const t = options && options.type ? String(options.type).toLowerCase() : "service";
    this.docType = t === "privacy" ? "privacy" : "service";
    this.updateTitle();
  },
  methods: {
    switchTab(type) {
      this.docType = type === "privacy" ? "privacy" : "service";
      this.updateTitle();
    },
    updateTitle() {
      wx.setNavigationBarTitle({
        title: this.docType === "privacy" ? "隐私保护指引" : "用户服务协议",
      });
    },
  },
};
</script>

<style scoped>
.legal-page {
  display: flex;
  flex-direction: column;
  height: 100vh;
  background: #f5f5f5;
}
.legal-tabs {
  display: flex;
  background: #ffffff;
  border-bottom: 1rpx solid #ececec;
  flex-shrink: 0;
}
.legal-tab {
  flex: 1;
  height: 88rpx;
  line-height: 88rpx;
  text-align: center;
  font-size: 28rpx;
  font-weight: 500;
  color: #6b7280;
  position: relative;
}
.legal-tab--active {
  color: #111827;
  font-weight: 700;
}
.legal-tab--active::after {
  content: "";
  position: absolute;
  left: 50%;
  bottom: 0;
  transform: translateX(-50%);
  width: 72rpx;
  height: 6rpx;
  border-radius: 999rpx;
  background: #dc2626;
}
.legal-scroll {
  flex: 1;
  height: 0;
}
.legal-card {
  margin: 24rpx;
  padding: 36rpx 30rpx;
  background: #ffffff;
  border-radius: 20rpx;
}
.doc-title {
  display: block;
  font-size: 34rpx;
  font-weight: 700;
  color: #111827;
  text-align: center;
}
.doc-meta {
  display: block;
  margin-top: 10rpx;
  font-size: 22rpx;
  color: #9ca3af;
  text-align: center;
}
.doc-lead {
  display: block;
  margin-top: 26rpx;
  padding: 20rpx 22rpx;
  border-radius: 14rpx;
  background: #f9fafb;
  font-size: 25rpx;
  line-height: 1.7;
  color: #4b5563;
}
.doc-sec {
  margin-top: 28rpx;
}
.sec-h {
  display: block;
  font-size: 28rpx;
  font-weight: 700;
  color: #111827;
  margin-bottom: 12rpx;
}
.sec-p {
  display: block;
  font-size: 25rpx;
  line-height: 1.75;
  color: #374151;
  margin-bottom: 10rpx;
}
.legal-bottom-spacer {
  height: 60rpx;
}
</style>
