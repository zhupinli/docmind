import ConfirmDialog from './ConfirmDialog';

export interface DeleteItem {
  id: number;
  name?: string;
  title?: string;
  filename?: string;
  sessionId?: string | number;
}

export interface DeleteConfirmDialogProps {
  open: boolean;
  item: DeleteItem | null;
  itemType: string;
  loading?: boolean;
  onConfirm: () => void;
  onCancel: () => void;
  customMessage?: React.ReactNode;
}

export default function DeleteConfirmDialog({
  open,
  item,
  itemType,
  loading = false,
  onConfirm,
  onCancel,
  customMessage,
}: DeleteConfirmDialogProps) {
  const getItemName = () => {
    if (!item) return '';
    return item.name || item.title || item.filename || item.sessionId || (item.id ? `ID: ${item.id}` : '');
  };

  const defaultMessage = item
    ? `确定要删除${itemType}“${getItemName()}”吗？删除后无法恢复。`
    : '';

  return (
    <ConfirmDialog
      open={open}
      title={`删除${itemType}`}
      message={customMessage || defaultMessage}
      confirmText="确定删除"
      cancelText="取消"
      confirmVariant="danger"
      loading={loading}
      onConfirm={onConfirm}
      onCancel={onCancel}
    />
  );
}
