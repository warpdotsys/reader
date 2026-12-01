import Vue from "vue";
import {
  Alert,
  Button,
  Divider,
  MessageBox,
  Notification,
  Message,
  Breadcrumb,
  BreadcrumbItem,
  Table,
  TableColumn,
  Popover,
  Loading,
  Input,
  Select,
  Option,
  Tag,
  Collapse,
  CollapseItem,
  Dialog,
  Checkbox,
  CheckboxGroup,
  ColorPicker,
  Slider,
  Form,
  FormItem,
  Switch,
  Link,
  RadioGroup,
  RadioButton,
  Pagination,
  InputNumber,
  Image,
  Badge,
  Tabs,
  TabPane,
  Dropdown,
  DropdownItem,
  DropdownMenu
} from "element-ui";

Vue.use(Alert);
Vue.use(Button);
Vue.use(Divider);
Vue.use(Breadcrumb);
Vue.use(BreadcrumbItem);
Vue.use(Table);
Vue.use(TableColumn);
Vue.use(Popover);
Vue.use(Input);
Vue.use(Select);
Vue.use(Option);
Vue.use(Tag);
Vue.use(Loading.directive);
Vue.use(Collapse);
Vue.use(CollapseItem);
Vue.use(Dialog);
Vue.use(Checkbox);
Vue.use(CheckboxGroup);
Vue.use(ColorPicker);
Vue.use(Slider);
Vue.use(Form);
Vue.use(FormItem);
Vue.use(Switch);
Vue.use(Link);
Vue.use(RadioGroup);
Vue.use(RadioButton);
Vue.use(Pagination);
Vue.use(InputNumber);
Vue.use(Image);
Vue.use(Badge);
Vue.use(Tabs);
Vue.use(TabPane);
Vue.use(Dropdown);
Vue.use(DropdownItem);
Vue.use(DropdownMenu);

Vue.prototype.$msgbox = MessageBox;
Vue.prototype.$message = Object.assign({}, Message, {
  info(message, duration) {
    const options = typeof message === "string" ? { message } : message;
    options.duration = duration || 1000;
    Message.info(options);
  },
  /*
   * 错误提示原来固定 2 秒。
   *
   * 但错误文案普遍是一整句中文（比如「加载书架失败 后端出错了（500），
   * 可稍后重试」二十多个字），2 秒读不完就消失了 —— 用户只看到眼前闪了一下。
   *
   * 按长度给时长：2.5 秒打底 + 每个字 120ms，封顶 8 秒。
   *   10 个字 → 3.7 秒
   *   26 个字 → 5.6 秒
   * 调用方显式传了 duration 的仍然以传入的为准。
   */
  error(message, duration) {
    const options = typeof message === "string" ? { message } : message;
    const len = String(options.message || "").length;
    options.duration = duration || Math.min(8000, 2500 + len * 120);
    Message.error(options);
  },
  success(message, duration) {
    const options = typeof message === "string" ? { message } : message;
    options.duration = duration || 1000;
    Message.success(options);
  }
});
Vue.prototype.$ELEMENT = {
  zIndex: 2100
};
Vue.prototype.$alert = MessageBox.alert;
Vue.prototype.$confirm = MessageBox.confirm;
Vue.prototype.$prompt = MessageBox.prompt;
Vue.prototype.$loading = Loading.service;
/* 全局可重试错误通知要用 $notify（见 main.js 的 $retryableError）。
   之前没注册，只有 $message，那个是一闪而过的 toast，没法挂重试入口。 */
Vue.prototype.$notify = Notification;
